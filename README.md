# Ring Spark（指间闪念）

基于官方 [OpenZilo-Connect](https://github.com/ziloai/OpenZilo-Connect) 的修改。中文名 **指间闪念**，是对经典「闪念胶囊」的一种致敬。

包名 `com.ringspark.app`，当前版本 **0.1.9**。安装包见 [Releases](https://github.com/qinzemin/ZiloEco-RingSpark/releases)，不随源码提交。

在戒指上长按说话，松手后写成一条闪念。单击戒指回到闪念信息流。本应用不内置 API Key。

BLE、OTA、授权，以及 `ring-core`、`connect-api` 的规范与实现，以 OpenZilo-Connect 仓库的 README、文档和 reference 为准。面向 [ComBodied AI](https://openzilo.com) / OpenZilo 可穿戴硬件。二次开发 OpenZilo-Connect 时，也可以参考这里的闪念、汇总与导出。

## 闪念

云服务配置和端侧 ASR 模型配置分开。默认 **云端优先**：填了百炼就走云端 ASR，失败且 SenseVoice 已就绪则本机兜底。也可改成端侧优先（模型就绪时不上云）。没填百炼、只下载了本机模型时，记闪念仍可用。

| | 本机模型 | 阿里云百炼 |
| --- | --- | --- |
| 记闪念 | SenseVoice Small int8，中英日韩粤；可作兜底或优先 | 填写推理地址和 API Key 后使用云端 ASR |
| 音频 | 留在手机上，不上传 | 发到百炼做识别 |
| 热词 | 不可用 | 可用 |
| 日报 / 周报 | 不支持 | 到点汇总；周日额外出周报；失败会重试 |

本机模型约 228 MB，从[魔搭](https://www.modelscope.cn/models/WEAAEW/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17)下载 `model.int8.onnx` 与 `tokens.txt`，不打进 APK。下载完成后校验大小和 SHA-256。日报和周报仍然只走[阿里云百炼](https://www.aliyun.com/product/bailian)；没填凭据时到点跳过。生成失败同一轮最多再打两次，仍失败则改期再跑。

信息流可以筛选、长按编辑、多选删除或合并复制。编辑页顶栏保存，底部删除。一键导出 JSON：`items[]` 中每条包含 `kind`（`note` / `daily` / `weekly`）、`createdAt`（毫秒），以及可读的 `date`（`yyyy-MM-dd`）和 `time`（`HH:mm:ss`）。锁屏记闪念在「闪念设置 → 后台识别」里申请忽略电池优化。

## 首次使用

1. 安装后打开应用，在设备页连上戒指。
2. 进入「闪念设置」。默认云端优先。
3. 打开「云服务配置」填写推理地址和 API Key，或打开「端侧 ASR 模型配置」下载 SenseVoice，等到「已就绪」。锁屏使用再打开「后台识别」。
4. 长按戒指说话，松手后信息流出现一条闪念。

热词、日报和周报都在填好百炼之后才可用。端侧优先且模型已就绪时，识别不上云。

## 硬件依赖

面向 [OpenZilo](https://github.com/ziloai) 智能戒指。开发套件 [OpenZilo Q](https://github.com/ziloai/OpenZilo#development-kits) 支持语音与手势，OpenZilo X 另含 PPG。

| 依赖 | 说明 |
| --- | --- |
| 戒指 | 扫描、连接、实时 Opus 音频与 OTA，均走蓝牙 LE |
| 固件 | [OpenZilo-Hardware](https://github.com/ziloai/OpenZilo-Hardware) 的 GitHub Releases |
| 协议与编解码 | [libopenzilo](https://github.com/ziloai/libopenzilo)；Android 包 [libopenzilo-android](https://central.sonatype.com/artifact/com.openzilo/libopenzilo-android)（本工程使用 `0.2.1`） |
| 文档 / CLI | [OpenZilo Python SDK](https://github.com/ziloai/OpenZilo)（live PCM、IMU、协议说明） |

查看、编辑和导出闪念不依赖戒指。连接设备、用戒指录音则需要硬件在身边。同一时间只能有一个 App 占用戒指 BLE。可以与其它包名的宿主（例如上游 `com.openzilo.connect`）同时安装，但不能同时连接。

系统要求 Android 8.0（API 26）及以上。Android 12 及以上连接戒指还需授予「附近的设备」权限。

## 相对上游 Connect 的增量

上游把语音识别和模型管理交给客户端。Ring Spark 把闪念做进宿主：

- **本机识别**：SenseVoice；默认可作云失败兜底，也可端侧优先
- **信息流**：筛选、长按编辑、多选删除或合并复制
- **定时汇总**：到点汇总自上一份日报至此刻的全部闪念；周日再生成周报；失败重试
- **一键导出**：带 `kind`、`createdAt`、`date`、`time` 的 JSON
- **豆包 SAEP**：声明屏幕操作策略

## 编译

需要 JDK 21、`python3`，并设置 `ANDROID_HOME`。Gradle wrapper 从 Maven Central 拉取 libopenzilo 与 [miuix](https://github.com/compose-miuix-ui/miuix)，并按校验和拉取 sherpa-onnx 运行时。不需要 submodule、Rust 或本机 NDK。`compileSdk` 为 37。首次编译会在仓库根目录生成 `credentials-salt`，用于加密本机保存的 API Key，已列入 `.gitignore`，不要提交。

在仓库根目录执行：

```bash
./gradlew testDebugUnitTest assembleDebug
```

调试 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`，使用本地 debug 签名，仅供开发。签名安装包从 [Releases](https://github.com/qinzemin/ZiloEco-RingSpark/releases) 下载。

## Android 应用接入

[`connect-api`](connect-api) 提供 Binder 客户端和 AIDL（`API_VERSION = 2`）。第三方 App 只需依赖该库，不必自行编译蓝牙实现。客户端写法可参考 [OpenZilo Input](https://github.com/ziloai/OpenZilo-Input) 与上游 Connect 文档，绑定目标改成本包：

1. 安装 Ring Spark，并在界面里连上戒指。
2. 在客户端 Manifest 中声明对 `com.ringspark.app` 的 package visibility，再调用 `ConnectClient.connect()`。本库的 `queries` 已指向该包名。连接 Ring Spark 请使用本仓库的 `connect-api`。Maven Central 上的 `com.openzilo:connect-api` 对应上游宿主 `com.openzilo.connect`。
3. 调用 `requestAuthorization()` 申请所需 scope，并用用户手势打开返回的授权 Intent。
4. 比较服务端 `apiVersion` 与 `ConnectClient.API_VERSION`。订阅 live 音频之前先订阅事件，用完后关闭 client。

本仓库暂无桌面或 iOS 宿主。上游官方 AAR 仍发布在 [Maven Central 的](https://central.sonatype.com/artifact/com.openzilo/connect-api) `com.openzilo:connect-api`。

## 工程结构

```
app/            闪念 UI、本机识别与百炼、汇总闹钟、OTA
ring-core/      BLE 会话、GATT、live、固件写入
connect-api/    Binder / AIDL，供其它 App 申请戒指能力
tools/          构建时按校验和拉取 sherpa-onnx 运行时
```

## 社区

与 OpenZilo 使用同一套社区渠道：

- 微信开发者群（见 [OpenZilo-Connect README](https://github.com/ziloai/OpenZilo-Connect#community)）
- [Discord](https://discord.gg/pTJZ3RMHA5)
- [GitHub Discussions](https://github.com/ziloai/OpenZilo/discussions)

## License

许可证为 [MPL-2.0](LICENSE)，与上游 Connect 相同。构建依赖固定版本的 libopenzilo-android（MPL-2.0）、miuix（Apache-2.0）与 sherpa-onnx（Apache-2.0）。SenseVoice 权重由应用从魔搭单独下载，不随 APK 分发。APK 内 `assets/licenses/` 附有许可证副本。硬件设计许可见 OpenZilo 的 [CERN-OHL-W-2.0](https://github.com/ziloai/OpenZilo/blob/main/LICENSES/CERN-OHL-W-2.0.txt)。品牌与第三方标识归各自权利人。
