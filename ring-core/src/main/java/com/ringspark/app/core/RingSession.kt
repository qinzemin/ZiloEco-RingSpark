package com.ringspark.app.core

import android.bluetooth.BluetoothDevice
import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.zilo.libopenzilo.*
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

internal class RingSession(
    context: Context,
    peer: BluetoothDevice,
    private val outgoingEvents: MutableSharedFlow<RingEvent>,
    private val epoch: Long,
    private val onFailure: (RingSession, Throwable) -> Unit,
) : AutoCloseable {
    private val dispatcher = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val engine = DeviceEngine(256u)
    private val generation = engine.open()
    private val ended = AtomicBoolean(false)
    private val pending = ConcurrentHashMap<ULong, CompletableDeferred<Packet>>()
    private val input = Channel<SessionInput>(256)
    private val eventQueue = Channel<RingEvent>(4_096)
    val otaPackets = Channel<Packet>(32)
    private var otaOwner: String? = null
    private var liveTicketId: ULong? = null
    private val transport = GattTransport(context, peer,
        onBytes = { bytes ->
            if (!ended.get() && input.trySend(SessionInput.Bytes(bytes)).isFailure) fail(IOException("Ring notification queue overflow"))
        },
        onClosed = { error ->
            if (!ended.get() && input.trySend(SessionInput.Closed(error)).isFailure) fail(error)
        },
    )

    init {
        scope.launch {
            for (message in input) {
                if (message is SessionInput.Closed) {
                    fail(message.error)
                    break
                }
                if (ended.get()) break
                try {
                    dispatch(engine.receive((message as SessionInput.Bytes).value, generation, now()))
                    val discarded = engine.takeDroppedCrcPackets()
                    if (discarded > 0u) Log.w("OpenZilo", "Discarded $discarded ring frames with invalid CRC")
                } catch (error: Throwable) { fail(error) }
            }
        }
        scope.launch {
            while (isActive && !ended.get()) {
                val deadline = engine.nextDeadline()
                val wait = if (deadline == null) 100L else (deadline.toLong() - now().toLong()).coerceIn(1, 100)
                delay(wait)
                dispatch(engine.tick(now()))
            }
        }
        scope.launch { for (packet in eventQueue) outgoingEvents.emit(packet) }
    }

    suspend fun connect() {
        try { transport.connect() } catch (error: Throwable) { fail(error); throw error }
    }

    suspend fun request(request: DeviceRequest, timeoutMs: Long = 10_000, owner: String? = null): Packet = withContext(dispatcher) {
        check(!ended.get()) { "Ring disconnected" }
        require(timeoutMs in 1..120_000) { "Invalid request timeout" }
        if (request is DeviceRequest.LiveSubscribe) return@withContext subscribeLive(request, timeoutMs, owner)
        val spec = prepareRequest(request)
        engine.checkAccess(spec.command, false)
        val response = spec.response
        if (response == null) {
            try {
                transport.send(engine.prepareSend(spec.command, spec.body, owner))
                Packet(spec.command, byteArrayOf(), 4u, 0u)
            } catch (error: Throwable) {
                if (!ended.get()) engine.interruptWrite(generation)
                fail(error)
                throw error
            }
        } else {
            val ticket = engine.begin(spec.command, response, spec.body, now(), timeoutMs.toULong(), owner)
            val result = CompletableDeferred<Packet>()
            pending[ticket.id] = result
            try {
                val packet = withTimeout(timeoutMs) {
                    try { transport.send(ticket.frame) }
                    catch (error: Throwable) { if (!ended.get()) engine.interruptWrite(generation); fail(error); throw error }
                    result.await()
                }
                if (otaOwner == null) {
                    when (request) {
                        is DeviceRequest.StartImu -> transport.setHighPriority(true)
                        is DeviceRequest.StopImu -> transport.setHighPriority(false)
                        else -> Unit
                    }
                }
                packet
            } finally {
                if (!result.isCompleted || result.isCancelled) {
                    if (!ended.get()) engine.cancel(ticket.id)
                    result.cancel()
                }
                pending.remove(ticket.id)
            }
        }
    }

    private suspend fun subscribeLive(request: DeviceRequest.LiveSubscribe, timeoutMs: Long, owner: String?): Packet {
        val spec = prepareRequest(request)
        engine.checkAccess(spec.command, false)
        Log.i(
            "OpenZilo",
            "LiveSubscribe enabled=${request.enabled} cmd=0x${spec.command.toInt().toString(16)} " +
                "response=${spec.response} body=${spec.body.toHex()}",
        )
        val existing = liveTicketId
        if (request.enabled && existing != null) {
            val waiter = pending[existing]
            if (waiter != null && waiter.isActive) {
                Log.i("OpenZilo", "LiveSubscribe already armed")
                return Packet(spec.command, byteArrayOf(), 4u, 0u)
            }
        }
        liveTicketId?.let { id ->
            pending.remove(id)?.cancel()
            if (!ended.get()) runCatching { engine.cancel(id) }
            liveTicketId = null
        }
        val response = spec.response
        if (response == null) {
            try {
                transport.send(engine.prepareSend(spec.command, spec.body, owner))
                if (otaOwner == null) transport.setHighPriority(request.enabled)
                return Packet(spec.command, byteArrayOf(), 4u, 0u)
            } catch (error: Throwable) {
                if (!ended.get()) engine.interruptWrite(generation)
                fail(error)
                throw error
            }
        }
        val engineTimeout = if (request.enabled) 120_000L else timeoutMs
        val ticket = engine.begin(spec.command, response, spec.body, now(), engineTimeout.toULong(), owner)
        val result = CompletableDeferred<Packet>()
        pending[ticket.id] = result
        try {
            transport.send(ticket.frame)
        } catch (error: Throwable) {
            pending.remove(ticket.id)
            if (!ended.get()) engine.cancel(ticket.id)
            if (!ended.get()) engine.interruptWrite(generation)
            fail(error)
            throw error
        }
        if (!request.enabled) {
            return try {
                withTimeout(timeoutMs) { result.await() }
            } finally {
                if (!result.isCompleted || result.isCancelled) {
                    if (!ended.get()) engine.cancel(ticket.id)
                    result.cancel()
                }
                pending.remove(ticket.id)
                if (otaOwner == null) transport.setHighPriority(false)
            }
        }
        val ackWaitMs = minOf(timeoutMs, LIVE_ACK_WAIT_MS)
        val packet = withTimeoutOrNull(ackWaitMs) { result.await() }
        if (packet != null) {
            pending.remove(ticket.id)
            liveTicketId = ticket.id
            if (otaOwner == null) transport.setHighPriority(true)
            Log.i("OpenZilo", "LiveSubscribe ACK ok cmd=0x${packet.command.toInt().toString(16)} body=${packet.body.toHex()}")
            return packet
        }
        liveTicketId = ticket.id
        Log.w("OpenZilo", "LiveSubscribe ACK pending after ${ackWaitMs}ms; keeping live session armed")
        return Packet(spec.command, byteArrayOf(), 4u, 0u)
    }

    suspend fun info(): DeviceInfo = parseSystemInfo(request(DeviceRequest.SystemInfo).body)

    suspend fun negotiate(): Capabilities? = withContext(dispatcher) {
        try {
            val reply = request(DeviceRequest.Capabilities, 3_000)
            parseSuccess(reply.body.copyOfRange(0, 2))
        } catch (error: RingRequestException) {
            if (ended.get()) throw error
            return@withContext (engine.finishDiscovery(generation, error.code, error.deviceCode?.toUShort()) ?: throw error).capabilities
        } catch (error: CoreException.Device) {
            if (ended.get()) throw error
            return@withContext (engine.finishDiscovery(generation, ErrorCode.DEVICE_REJECTED, error.code) ?: throw error).capabilities
        } catch (error: kotlinx.coroutines.TimeoutCancellationException) {
            if (ended.get()) throw error
            return@withContext (engine.finishDiscovery(generation, ErrorCode.TIMEOUT, null) ?: throw error).capabilities
        }
        check(!ended.get()) { "Ring disconnected during capability discovery" }
        checkNotNull(engine.finishDiscovery(generation, null, null)).capabilities
    }

    suspend fun acquireFirmware(owner: String) = withContext(dispatcher) {
        check(!ended.get()) { "Ring disconnected" }
        engine.checkAccess(1005u, false)
        engine.acquireOperation(ExclusiveOperation.FIRMWARE_UPDATE, owner)
        otaOwner = owner
        transport.prioritizeFirmware()
    }

    suspend fun sendFirmware(frame: ByteArray, owner: String) = withContext(dispatcher) {
        check(otaOwner == owner && !ended.get()) { "Firmware operation does not own this connection" }
        try { transport.send(frame) }
        catch (error: Throwable) { if (!ended.get()) engine.interruptWrite(generation); fail(error); throw error }
    }

    private fun dispatch(deliveries: List<Delivery>) {
        for (delivery in deliveries) when (delivery) {
            is Delivery.Response -> {
                Log.i(
                    "OpenZilo",
                    "BLE response cmd=0x${delivery.packet.command.toInt().toString(16)} " +
                        "body=${delivery.packet.body.size} hex=${delivery.packet.body.toHex()}",
                )
                pending.remove(delivery.requestId)?.complete(delivery.packet)
            }
            is Delivery.Failure -> {
                Log.w("OpenZilo", "BLE failure ${delivery.message} code=${delivery.code}")
                pending.remove(delivery.requestId)?.completeExceptionally(
                    RingRequestException(delivery.message, delivery.code, delivery.recovery, delivery.deviceCode?.toInt()),
                )
            }
            is Delivery.Fault -> { fail(RingRequestException(delivery.message, delivery.code, delivery.recovery)); return }
            is Delivery.Event -> {
                val packet = delivery.packet
                if (otaOwner != null && packet.command.toInt() in setOf(1105, 2001, 2201)) {
                    if (otaPackets.trySend(packet).isFailure) { fail(IOException("Firmware response queue overflow")); return }
                }
                engine.captureTimeSync(packet, generation, wallTime())?.let { request ->
                    scope.launch {
                        try {
                            transport.sendPrepared {
                                check(!ended.get()) { "Ring disconnected before time reply" }
                                engine.prepareTimeSyncReply(request, wallTime())
                            }
                        } catch (error: Throwable) { fail(error) }
                    }
                }
                val event = RingEvent(epoch, packet, engine.acceptLiveEvent(packet, generation))
                val command = packet.command.toInt()
                if (command != 0x605) {
                    val rec = if (command == 0x50a && packet.body.size >= 6) {
                        val err = ((packet.body[0].toInt() and 255) shl 8) or (packet.body[1].toInt() and 255)
                        val idx = ((packet.body[2].toLong() and 255) shl 24) or
                            ((packet.body[3].toLong() and 255) shl 16) or
                            ((packet.body[4].toLong() and 255) shl 8) or
                            (packet.body[5].toLong() and 255)
                        "saved error=$err fileIndex=$idx"
                    } else null
                    Log.i(
                        "OpenZilo",
                        "BLE event cmd=0x${command.toString(16)} live=${event.live != null} " +
                            "body=${packet.body.size} hex=${packet.body.toHex()}${rec?.let { " recording=$it" } ?: ""}",
                    )
                }
                if (eventQueue.trySend(event).isFailure) { fail(IOException("Ring event consumers are too slow")); return }
            }
        }
    }

    private fun fail(error: Throwable) {
        if (ended.get()) return
        terminate(error)
        onFailure(this, error)
    }

    override fun close() = terminate(IOException("Ring disconnected"))

    private fun terminate(error: Throwable) {
        if (!ended.compareAndSet(false, true)) return
        transport.close()
        input.close()
        eventQueue.close()
        otaPackets.close(error)
        for (future in pending.values) future.completeExceptionally(error)
        pending.clear()
        scope.launch {
            engine.disconnect(generation)
            engine.close()
            scope.cancel()
        }
    }

    companion object {
        private const val LIVE_ACK_WAIT_MS = 1_500L
        private fun now(): ULong = SystemClock.elapsedRealtime().toULong()
        private fun wallTime(): UInt = (System.currentTimeMillis() / 1000).toUInt()
        private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}

class RingRequestException(
    message: String,
    val code: ErrorCode,
    val recovery: Recovery,
    val deviceCode: Int? = null,
) : IOException(message)
