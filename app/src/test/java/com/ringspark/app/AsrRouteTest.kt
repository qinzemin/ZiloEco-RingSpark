package com.ringspark.app

import com.ringspark.app.asr.AsrPrefer
import com.ringspark.app.asr.AsrRoute
import com.ringspark.app.asr.resolveAsrRoute
import org.junit.Assert.assertEquals
import org.junit.Test

class AsrRouteTest {
    @Test fun defaultPrefersCloudAndFallsBackToLocal() {
        assertEquals(AsrPrefer.CLOUD_FIRST, AsrPrefer.fromStored(null, null))
        assertEquals(AsrPrefer.CLOUD_FIRST, AsrPrefer.fromStored(null, "bailian"))
        assertEquals(
            AsrRoute.CLOUD,
            resolveAsrRoute(AsrPrefer.CLOUD_FIRST, cloudReady = true, localReady = true),
        )
        assertEquals(
            AsrRoute.LOCAL,
            resolveAsrRoute(AsrPrefer.CLOUD_FIRST, cloudReady = false, localReady = true),
        )
        assertEquals(
            AsrRoute.SETUP,
            resolveAsrRoute(AsrPrefer.CLOUD_FIRST, cloudReady = false, localReady = false),
        )
    }

    @Test fun legacyOnDeviceBecomesOnDeviceFirst() {
        assertEquals(AsrPrefer.ON_DEVICE_FIRST, AsrPrefer.fromStored(null, "on_device"))
        assertEquals(
            AsrRoute.LOCAL,
            resolveAsrRoute(AsrPrefer.ON_DEVICE_FIRST, cloudReady = true, localReady = true),
        )
        assertEquals(
            AsrRoute.CLOUD,
            resolveAsrRoute(AsrPrefer.ON_DEVICE_FIRST, cloudReady = true, localReady = false),
        )
        assertEquals(AsrPrefer.CLOUD_FIRST, AsrPrefer.fromStored("cloud_first", "on_device"))
    }
}

class MergeSelectedTextTest {
    @Test fun joinsByCreatedAtWithBlankLine() {
        val text = mergeSelectedText(
            listOf(
                30L to " later ",
                10L to "first",
                20L to "mid",
            ),
        )
        assertEquals("first\n\nmid\n\nlater", text)
    }
}

class FlashDigestRetryTest {
    @Test fun reschedulesFifteenMinutesThenHoursUntilNextSlot() {
        val now = 1_000_000L
        val nextSlot = now + 8L * 60 * 60 * 1000
        assertEquals(now + 15L * 60_000, FlashDigestRetry.nextRescheduleAt(0, now, nextSlot))
        assertEquals(now + 60L * 60_000, FlashDigestRetry.nextRescheduleAt(1, now, nextSlot))
        assertEquals(now + 4L * 60 * 60_000, FlashDigestRetry.nextRescheduleAt(2, now, nextSlot))
        assertEquals(null, FlashDigestRetry.nextRescheduleAt(3, now, nextSlot))
        assertEquals(null, FlashDigestRetry.nextRescheduleAt(0, now, now + 60_000))
    }

    @Test fun alarmPrefersPendingRetryBeforeNextSlot() {
        val now = 1_000_000L
        val nextSlot = now + 24L * 60 * 60 * 1000
        val retry = now + 15L * 60_000
        assertEquals(retry, FlashDigestRetry.pickAlarmAt(now, nextSlot, retry))
        assertEquals(nextSlot, FlashDigestRetry.pickAlarmAt(now, nextSlot, null))
        assertEquals(nextSlot, FlashDigestRetry.pickAlarmAt(now, nextSlot, nextSlot + 1))
        assertEquals(now + 5_000L, FlashDigestRetry.pickAlarmAt(now, nextSlot, now - 1))
    }
}
