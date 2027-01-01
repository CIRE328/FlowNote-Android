# FlowNote · 接力式 AI 学习流（Android）

**FlowNote** 是一款面向学习全过程的 Android 原生应用，第二十届全国大学生软件创新大赛作品（赛题一「AI 赋能学习生产力——面向移动终端的场景创新」）。应用围绕「采集 → 核对入库 → 资料与目标 → 复习 → 学习者画像 → 跨设备接力」的闭环，把课堂与课下产生的板书、语音、手写、文档和音视频转化为可核对、可复习、可沉淀的个人知识库。

- **包名与版本**：`com.flownote.learning`，版本 `1.8.0`（versionCode `1008000`）
- **系统要求**：Android 12（API 31）及以上；`compileSdk` / `targetSdk` 均为 37
- **语言与架构**：全 Kotlin，单 Activity + Jetpack Compose，四层结构 `ui`（Screen / Content / UiState / Action）→ `vm`（AppViewModel + 10 个屏级 ViewModel）→ `domain`（UseCase + SessionRepository）→ `data`（Room / DataStore），端侧与云端能力位于 `model`；分层约束由 `tools/check_ui_layer.py` 守卫
- **本地优先、端云协同**：端侧识别、统计、复习、画像与接力均可离线完成；云端大模型与联网检索为可选能力，由用户自行配置兼容 OpenAI 协议的服务，应用不内置任何密钥或代理
- **空白起步**：首次启动不含演示/测试数据，所有内容来自用户采集或导入；测试夹具仅存在于 `app/src/test`

## 一、快速开始

环境要求：Android Studio（支持 AGP 9.5.3）或 JDK 25、Android SDK Platform 37（Android 17）、Build-Tools 36+。Gradle 守护进程与编译目标统一为 JDK 25（`gradle/gradle-daemon-jvm.properties` 的 `toolchainVersion=25`，`compileOptions` 与 Kotlin `jvmTarget` 同为 25）。

```bash
# Windows
gradlew.bat :app:assembleDebug
gradlew.bat :app:testDebugUnitTest

# macOS / Linux
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
```

- Debug APK 输出在 `app/build/outputs/apk/debug/`，按 ABI 拆分为 `app-<abi>-debug.apk`（`arm64-v8a` 与 `x86_64`），真机安装 arm64-v8a、模拟器安装 x86_64；也可直接用 Android Studio 打开本目录运行 `app`。
- `gradle/wrapper/gradle-wrapper.properties` 使用 Gradle 9.9.4；`settings.gradle.kts` 中依赖仓库优先使用阿里云镜像，并保留官方仓库兜底。
- 首次启动为空白数据：请先在「采集」页新建会话；没有任何会话时，点击任意采集入口都会提示「请先新建一个会话」。
- 云端能力：右上角菜单「设置 → 在线大模型」，填写服务地址（必须以 `https://` 开头）、API Key 与模型名并开启总开关。联网搜索默认关闭（内置必应 RSS，无需 Key），需在「设置 → 在线大模型 → 联网检索」中显式开启，开启后可改用自定义检索端点。
- **语言**：界面语言默认跟随设备语言，可在设置中以可搜索下拉菜单选择，Android 13+ 同时接入系统「应用语言」设置并双向同步（`locales_config` 仅声明 172 个有译文基础语言及其地区变体）；切换原地生效（不重建 Activity），并适配 RTL。当前 168 个 locale 有完整译文（简体中文、英文基线，其余机器翻译 + 校对），支持 `<plurals>` 复数规则、本地化标点与 169 个语言 tag 的画像提示词关键词；其余小语种回退英文并在语言下拉项与设置页提示翻译不完善。外观支持跟随系统 / 浅色 / 深色，取色支持莫奈取色与自定义颜色，按 Material 3 surface 角色分层并统一使用描边图标，主/二级页顶栏切换带淡入淡出与伸缩过渡。

## 二、功能概览

### 2.1 采集
- **会话**：标明课堂或课下，支持新建、切换、编辑与删除（删除同步清理笔记、确认库、资料库镜像、复习进度与未共享媒体）。
- **拍照识别**：系统相机 + 框选裁剪 → ML Kit 中文 OCR（离线，长边 2048 降采样）；端侧失败且云端就绪时回退视觉大模型。
- **相册选图**：系统 Photo Picker，复制到应用沙箱后走同一 OCR 流程。
- **实时语音转写**：`SpeechRecognizer` 支持设备语言列表中的任意 BCP-47 语言（与界面语言独立，默认跟随设备语言），端侧离线优先、系统识别回退，中间结果实时显示，单次 55 秒自动续接，前台服务保活。
- **录音**：`AudioRecord` 录制 16 kHz 单声道 WAV，支持暂停 / 继续 / 取消；录音笔记可在笔记页回放与转写。
- **手写批注**：全屏 Canvas 画板（5 色画笔、橡皮、粗细、清除与确认清空），导出 PNG 保存为笔记。
- **标记存疑**：输入问题生成手动存疑笔记（待确认）。
- **采集后翻译**：可选开关，支持分别选择源语言与目标语言（默认源语言英语、目标语言为当前界面语言，切换界面语言时自动重置方向），调用云端将新采集文本译为独立译文笔记（待确认），原文保留在 `originalText`。
- **课下导入**：PDF / DOCX / PPTX 抽取文本（PDF 扫描件渲染前 12 页 OCR）；音视频读取元数据，可按需云端转写（单文件上限 25 MB）。
- **最近采集**：横向轮播最近 3 条笔记，点击定位到笔记页。
- 未确认入库的内容只留在「笔记」页，不进入资料库，也不参与画像统计。

### 2.2 笔记
- 顶部会话条与「管理」面板；入库进度卡；译文笔记支持「原文-译文对照阅读」双栏视图。
- **笔记卡片**：展示序号、来源、场景、核对状态、创建时间、正文、媒体、术语标签、来源引用、置信度与修正历史。
- **操作**：
  - **放入资料库**：写入确认库、校验状态与资料库镜像并刷新画像 / 小组件，任一步失败回滚；录音笔记须先转写为文字。
  - **修正**：仅未入库笔记，记录「原文 → 新文 + 时间」留痕，置信度置 1.0，不自动入库。
  - **AI 优化**：云端润色 / 梳理，先预览后「应用并入库」。
  - **结合画像找疑点**：云端严格 JSON 且引用原文逐字校验，不可用或关闭时降级为端侧多信号加权；采纳后置为待确认并可能移出资料库。
  - **朗读 / 播放**：系统 TTS 按句分段（每段 ≤180 字）并选发音；录音与音频支持播放、进度与停止。
  - **转写为文字**：云端 `/audio/transcriptions` 优先，Android 13+ 系统端侧音频文件转写兜底。
  - **撤销入库 / 删除**：同步清理确认库、镜像、复习状态及未被引用的沙箱媒体。
- 在「资料」页编辑已入库镜像的正文会同步回写笔记与确认库。

### 2.3 资料与目标
- **资料整理**：本地搜索；手动添加或从 PDF / DOCX / PPTX / TXT / MD 导入；一键分类（云端，失败降级为端侧 TF-IDF 聚簇 + 抽取式摘要，结果须点击「保存分类结果」才写回）；单条可改分类、编辑、删除。资料语言使用 BCP-47 tag（如 `zh-CN` / `en-US` / `ja-JP`），支持界面语言显示、自动检测与旧数据自动归一化，用于外文译文摘要与画像统计。
- **目标与计划**：设定周期目标（每日 / 每周 / 每月，场景与 10~2000 分钟预算）；计划强制区分【课堂内】/【课下】两节，云端失败降级为本地排期算法；拆分为未来 7 天每日计划，可写入系统日历并添加提前 10 分钟提醒（需日历读写权限）。

### 2.4 复习
- **知识点卡**：仅由已入库笔记生成（按句拆分最多 4 个原子知识点），按术语与句式出题；**错题卡**只来自真实错误事件（对知识卡选择「需巩固」），「已攻克」归档。
- **间隔重复**：简化 SM-2（首次 1 天 / 第二次 3 天，之后按 `间隔 × ease` 增长，上限 365 天；ease 范围 1.3~2.8）；同一张卡 10 分钟内重复评分不计入排期。
- **复习提醒**：`AlarmManager.setAndAllowWhileIdle` 在最近到期时间唤醒（无需精确闹钟权限），到期卡片每 12 小时最多重复提醒一次；Android 13+ 需通知权限；通知渠道名称与描述随界面语言切换自动刷新；支持「立即发送复习提醒」。
- **桌面小组件**：2×2 显示今日待复习数量，文案与配色跟随应用当前设置。

### 2.5 学习者画像
- **八维统计**（仅本机数据）：学习偏向 VARK、课程分布、知识点热度、薄弱环节、掌握度、学习时段、课堂 / 课下、资料偏好；提供摘要、环形饼图与「数据口径」说明。
- **VARK 校准**：可手动指定或恢复默认推断，校准会改写主导偏向并持久化。
- **画像快照**：JSON 快照 + 版本签名，签名一致直接复用，变化后重算落盘；上传云端时只发紧凑摘要（约 800~900 字）。
- **学习规划问答**：云端生成（`profileQA`），标注引用维度与「云端生成 · AI 建议」，支持取消与有用 / 无用反馈。
- **端侧技能辅助**：云端模型经 OpenAI `tools` 协议调用 4 个本机技能（`edge_ocr` / `edge_nlp_terms` / `edge_read_aloud` / `edge_note_stats`），最多 3 轮，副作用技能需用户确认。

### 2.6 跨设备接力
- 面向任意安装了 FlowNote 的 Android 设备：Wi-Fi 直连、同一 Wi-Fi 局域网、蓝牙、NFC（HCE / NDEF）、系统分享 / 深链、JSON 文件导出导入。
- 四条无线通道的载荷均为配对码密封的密文信封（PBKDF2 + AES-256-GCM），同一 `packageId` 只允许导入一次；JSON 导出 / 分享为明文，导入同样要求配对码验签；与 1.8.0 之前版本不互通。
- 接力包固定 7 天有效期与 FNV-1a 校验，按会话 / 笔记 id 合并（保护等级 已核对 / 已修正 > 待确认 > 未核对），媒体文件本体不随包迁移；外部入口导入需在弹窗确认后才合并。
- 接力记录最多保存 20 条；同一时间只使用一个无线通道，离开页面自动取消任务并关闭监听。

### 2.7 设置与数据管理
- **在线大模型**：总开关 + 7 个功能子开关（采集后翻译、音频云端转写、疑点发现、资料整理、目标计划、画像问答、笔记优化）；API Key 经 Tink AEAD + Android Keystore 加密保存；支持测试连接与清除配置。
- **联网检索**：默认关闭；自定义端点必须 `https://`，失败不回退必应 RSS，如实标注「未联网检索」。
- **外观 / 触感 / 语言**：外观与取色见快速开始；语言偏好保存在独立 SharedPreferences `flownote_ui`（API 33+ 以系统应用语言为准，不随「清除所有信息」清空）；触感反馈默认开启。
- **数据管理**：两档清除均二次确认、失败回滚——「清除所有信息」清空业务数据、配置与密钥并重启应用；「删除笔记、接力与复习进度」保留资料库、目标计划、画像校准与配置。
- 面板：快速上手、功能说明、关于。

## 三、端侧与云端能力

| 能力 | 实现 |
|---|---|
| 图片 OCR | ML Kit `text-recognition-chinese` 16.0.1（模型随 APK 打包，离线）；不可用且云端已配置时回退视觉模型 |
| 实时语音 / 系统音频转写 | `SpeechRecognizer`（API 31+ 优先 `createOnDeviceSpeechRecognizer`，API 33+ 启动前 `checkRecognitionSupport` 预检）；API 33+ `EXTRA_AUDIO_SOURCE` 端侧文件转写 |
| 录音 / 朗读 / 播放 | `AudioRecord`（16 kHz 单声道 PCM16 WAV）；系统 `TextToSpeech`；`MediaPlayer` |
| 文档解析 | PDFBox-Android 2.0.27.0 + `PdfRenderer` + 原生 Zip 解析 OOXML |
| 术语抽取 | 云端结构化抽取；未配置时降级为多语言规则切词 + 停用词 |
| 持久化与凭据 | Room `flownote.db`（按行 diff 写入、跨表事务）+ Preferences DataStore（设置 / 快照 / 接力包）+ Tink AEAD（主密钥由 Android Keystore 托管） |

云端统一走 OpenAI 兼容协议：`/chat/completions`（含 `tools`、`response_format`）、`/audio/transcriptions`、联网检索（必应 RSS 或自定义 GET 端点）。各云端功能都会检查总开关、配置完整性（`https://` + Key + 模型名）与对应子开关；不满足时短路并提示，有端侧能力的按功能降级（端侧规则与学习统计、端侧关键词聚簇与抽取式摘要、本地排期算法、规则切词）并如实标注来源。只读推理遇 429 / 502 / 503 / 瞬时超时退避 800 ms 重试 1 次；模型不支持 `tools` 时仅当 400 与 tool/function 相关才去掉工具重试一次并标记降级。

## 四、技术栈

- **构建**：AGP 9.5.3、Gradle 9.9.4、Kotlin 2.5.0（含 Serialization）、KSP 2.3.16、JVM 25、`compileSdk` / `targetSdk` 37、`minSdk` 31；release 开启 R8 与资源压缩；按 ABI 拆分仅产出 `arm64-v8a` / `x86_64`（`packaging.jniLibs.excludes` 剔除 32 位库）。
- **UI**：Compose BOM `2026.08.00`、Material 3 `1.5.0`（Expressive）、`com.google.android.material:material:1.14.0`、`activity-compose:1.11.0`、`core-ktx:1.17.0`、`lifecycle:2.9.4`、`appcompat:1.8.0`、`coroutines:1.10.2`。
- **数据与安全**：Room `2.8.5`、Preferences DataStore `1.3.0`、kotlinx.serialization-json `1.9.0`、Tink `1.24.0` + Android Keystore。
- **AI / 解析**：ML Kit `text-recognition-chinese:16.0.1`、PDFBox-Android `2.0.27.0`。
- **测试**：JUnit 4.13.2、`androidx.test` 1.7.0、`ext:junit` 1.3.0、Espresso 3.7.0、Compose `ui-test-junit4`（含 `ui-test-manifest`）。

## 五、工程结构

```
FlowNote-Android/
├── app/
│   ├── build.gradle.kts                 应用配置与依赖
│   ├── schemas/                         Room 导出 schema（1~4）
│   └── src/
│       ├── main/kotlin/com/flownote/learning/
│       │   ├── FlowNoteApp.kt / MainActivity.kt   应用初始化与单 Activity 入口
│       │   ├── data/        Room 实体、DAO、数据库与迁移
│       │   ├── domain/      UseCase 与 SessionRepository / SessionEditor
│       │   ├── di/          AppContainer：手动依赖容器与 ViewModel 工厂
│       │   ├── model/       端侧与云端能力（OCR、语音、TTS、解析、检索、接力、画像、复习、存储、多语言）
│       │   ├── ui/          主题、通用组件与 10 屏四件套（XxxScreen / Content / UiState / Action）
│       │   ├── vm/          AppState、AppViewModel 与 10 个屏级 ViewModel
│       │   └── widget/      2×2 复习小组件
│       ├── main/res/        drawable / layout / values（英文回退）/ 168 个翻译 locale / values-night / xml
│       ├── test/            JVM 单元测试（84 个）
│       └── androidTest/     仪器测试（87 个 @Test）
├── tools/                   check_ui_layer.py / check_abi_64bit.py / verify_migration.py + 语言配置生成与翻译流水线
└── .github/workflows/android.yml   CI
```

## 六、测试与 CI

- **单元测试**（84 个）：覆盖模型与序列化、接力、复习、画像、云端规则、存储失败回滚、多语言、用例层与 UI 纯函数，基于内存后端，不写用户数据、不访问网络。
- **仪器测试**（87 个 `@Test`，20 个测试文件）：Room 1→2→3→4 迁移、DAO 契约、事务回滚、端侧 OCR / PDFBox 冒烟、接力配对与验签、10 屏 Compose UI 渲染，需设备或模拟器：

```bash
# Windows
gradlew.bat :app:connectedDebugAndroidTest

# macOS / Linux
./gradlew :app:connectedDebugAndroidTest
```

- **CI**（`.github/workflows/android.yml`）：迁移 SQL 校验、UI 分层守卫、lint（`MissingTranslation` / `UnusedResources` 按错误处理）、单测、debug / androidTest 编译、release 构建（R8）、64 位 ABI 守卫，并归档 release APK、`mapping.txt`、单测与 lint 报告。CI 不执行仪器测试，仅保证其可编译。

## 七、权限说明

| 权限 | 用途 |
|---|---|
| `INTERNET`、`ACCESS_NETWORK_STATE` | 云端大模型、联网检索、能力探测 |
| `RECORD_AUDIO` | 实时语音转写、录音 |
| `POST_NOTIFICATIONS` | 复习提醒、语音采集前台服务常驻通知（Android 13+） |
| `RECEIVE_BOOT_COMPLETED` | 开机或应用更新后重新调度复习提醒 |
| `READ_CALENDAR`、`WRITE_CALENDAR` | 每日计划写入系统日历 |
| `FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_MICROPHONE` | 语音采集前台服务 |
| `ACCESS_WIFI_STATE`、`CHANGE_WIFI_STATE`、`CHANGE_WIFI_MULTICAST_STATE`、`NEARBY_WIFI_DEVICES` | Wi-Fi 直连与局域网接力 |
| `ACCESS_FINE_LOCATION`、`ACCESS_COARSE_LOCATION`（仅 API 31–32） | Android 12/12L 的 Wi-Fi 发现 |
| `BLUETOOTH_CONNECT` | 蓝牙接力（不扫描、不广播） |
| `NFC` | NFC 碰一碰与 NDEF 标签读写 |

相机、麦克风、NFC、蓝牙、Wi-Fi 等硬件均声明 `required="false"`；拍照使用系统相机，不申请 `CAMERA` 权限。

## 八、已知边界

- **云端能力取决于用户配置**：不内置密钥或代理，地址与自定义检索端点必须 `https://`，接口兼容性因服务商而异（`tools`、`response_format`、`/audio/transcriptions` 不支持时按降级策略处理并如实提示）。
- **OCR / ASR / TTS 依赖设备能力**：端侧识别依赖系统语音服务与对应语言包，缺失或不可用时按既有回退链路如实提示，实时语音转写不自动切云端；模拟器通常无真实麦克风。
- **多语言**：168 个 locale 有完整译文（含 `<plurals>` 复数与本地化标点），系统应用语言仅声明 172 个受支持语言；其余小语种保留在应用内语言列表中并回退英文，极少数低资源语言的个别新增长句也暂回退英文；翻译走云端，无端侧离线翻译。
- **录音转写**：Android 没有系统级离线文件转写接口，Android 12 只能依赖云端；单文件上限 25 MB；转写后置为待确认。
- **课下音视频**：视频暂不支持应用内播放、不随接力包迁移；长视频切片未实现。
- **中文分词与实体抽取**：未配置云端或开关关闭时降级为规则切词（中文 bigram + 停用词），不声称语义级分词；入库术语标签可能缺失。
- **疑点发现为 AI 推断**：结果可能不准确，采纳前需用户确认。
- **画像为统计而非测评**：VARK 由记录来源推断；知识点热度未做同义词合并；掌握度只覆盖产生过复习反馈的卡片；样本少于 3 条时提示不稳定。
- **系统日历**：已写入事件按 event id 更新，不支持删除已写入事件；需存在可写日历并授予读写权限。
- **多通道接力**：依赖硬件与系统能力（模拟器通常无 NFC / 蓝牙 / Wi-Fi Direct）；100 KB 为包内提示阈值，受单包 2M 字符 / 4 MB 帧与 NFC 16 KB 上限约束，超过上限生成仅会话索引包；接力包保存在本机 DataStore 且未加密；外部入口导入需确认；与 1.8.0 之前版本不互通。
- **本地存储**：除云端密钥外数据未加密；`allowBackup="false"` 且排除云备份 / 设备迁移；卸载或清除应用数据将丢失全部内容。
- **旧版本升级**：1.8.0 起不再兼容旧数据，从 1.7 及更早版本覆盖安装后本地数据与云端配置视为不存在。
- **系统版本与界面**：最低 Android 12（API 31），低于该版本仅显示拒绝提示页；不区分设备类型，不提供按设备类型切换布局。
- **语言切换**：切换前已显示的临时状态文案（进行中的识别 / 导入进度、上次测试连接结果等）在下次更新前保留旧语言；API 31–32 仅支持应用内选择与跟随系统语言。
