# FlowNote · 接力式 AI 学习流（Android）

**FlowNote** 是一款面向学习全过程的 Android 原生应用，第二十届全国大学生软件创新大赛作品（赛题一「AI 赋能学习生产力——面向移动终端的场景创新」）。应用围绕「采集 → 核对入库 → 资料与目标 → 复习 → 学习者画像 → 跨设备接力」的闭环，把课堂与课下零散产生的板书、语音、手写、文档和音视频转化为可核对、可复习、可沉淀的个人知识库。

- **包名与版本**：`com.flownote.learning`，版本 `1.8.0`（versionCode `1008000`）
- **系统要求**：Android 12（API 31）及以上；`compileSdk` / `targetSdk` 均为 37（Android 17）
- **语言与架构**：全 Kotlin，单 Activity + Jetpack Compose，四层结构 `ui`（Screen / Content / UiState / Action）→ `vm`（AppViewModel + 10 个屏级 ViewModel）→ `domain`（UseCase + SessionRepository）→ `data`（Room / DataStore），端侧与云端能力位于 `model`；分层约束由 `tools/check_ui_layer.py` 守卫，多语言方案见 `docs/locale-support-plan.md`
- **本地优先、端云协同**：端侧识别、统计、复习、画像与接力均可离线完成；云端大模型与联网检索为可选能力，由用户自行配置兼容 OpenAI 协议的服务，应用不内置任何密钥或代理
- **空白起步**：首次启动不含演示/测试数据，所有内容来自用户采集或导入；测试夹具仅存在于 `app/src/test`

**典型使用流程**

1. 在「采集」页新建并选择一个学习会话，标明课堂或课下；通过拍照、相册、实时语音转写、录音、手写批注或课下导入记录内容。
2. 在「笔记」页逐条核对记录：需要时修正、用云端 AI 优化、结合画像找疑点；确认无误后点击「放入资料库」，记录才会参与画像并进入资料库。
3. 在「资料」页添加或导入资料并按画像一键分类；在「目标与计划」中设定周期目标，按画像生成计划并添加到系统日历。
4. 在「复习」页由已入库笔记生成知识点卡，按间隔重复自测；「需巩固」会生成错题卡，到达复习时间自动提醒。
5. 在「画像」页查看八维统计与饼图、校准学习偏向、进行学习规划问答。
6. 在「跨设备接力」中把当前会话打包，通过 Wi-Fi 直连、同一 Wi-Fi 局域网、蓝牙、NFC、系统分享或 JSON 文件传到另一台安装了 FlowNote 的 Android 设备。

---

## 一、快速开始

环境要求：Android Studio（支持 AGP 9.5.3）或 JDK 25、Android SDK Platform 37（Android 17）、Build-Tools 36+。Gradle 守护进程与编译目标统一为 JDK 25（`gradle/gradle-daemon-jvm.properties` 的 `toolchainVersion=25`，`compileOptions` 与 Kotlin `jvmTarget` 同为 25），JDK 17 无法完成构建。

```bash
# Windows
gradlew.bat :app:assembleDebug
gradlew.bat :app:testDebugUnitTest

# macOS / Linux
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
```

- Debug APK 输出：`app/build/outputs/apk/debug/` 下按 ABI 拆分的两个包（`arm64-v8a` 与 `x86_64`，文件名形如 `app-<abi>-debug.apk`，以实际构建产物为准）；真机安装 arm64-v8a、模拟器安装 x86_64，不再产出单一的 `app-debug.apk`；也可直接用 Android Studio 打开本目录并运行 `app`。
- `gradle/wrapper/gradle-wrapper.properties` 使用 `https://services.gradle.org/distributions/gradle-9.9.4-bin.zip`（Gradle 9.9.4）。
- `settings.gradle.kts` 中依赖仓库优先使用阿里云镜像（google / public / gradle-plugin），并保留官方仓库兜底。
- 首次启动为空白数据：请先在「采集」页新建会话；没有任何会话时，点击任意采集入口都会提示「请先新建一个会话」。
- 不配置云端也可使用全部端侧能力；如需云端能力：右上角菜单「设置 → 在线大模型」，填写服务地址、API Key 与模型名并开启（服务地址必须以 `https://` 开头）。
- 联网搜索默认关闭（内置必应 RSS，无需 Key）；需在「设置 → 在线大模型 → 联网检索」中显式开启，开启后可改用自定义检索端点。未开启时不发起任何检索请求，也不会外发笔记内容。
- **语言**：界面语言默认跟随设备语言，可在设置中以可搜索下拉菜单选择设备支持的语言；Android 13+ 同时接入系统「应用语言」设置并与应用内选择双向同步。当前 168 个 locale 有完整译文（简体中文、英文基线，其余机器翻译 + 校对），其余小语种回退英文并在语言下拉项与设置页提示翻译不完善；语言切换原地生效（进程内语言快照原地重组，不重建 Activity、不闪烁，并适配 RTL 布局方向）。外观支持跟随系统 / 浅色 / 深色，以及莫奈取色 / 自定义颜色。

---

## 二、页面与核心功能

### 2.1 主界面与导航

- **顶栏**：`MediumFlexibleTopAppBar`（可折叠大标题，随滚动收起），标题随页面在「学习采集 / 结构化笔记 / 资料与目标 / 复习闭环 / 学习者画像 / 跨设备接力」之间切换；右侧提供「跨设备接力」图标入口与「更多菜单」。
- **更多菜单**：设置 / 快速上手 / 功能说明 / 关于，以底部面板（Bottom Sheet）展示。
- **底部导航**：5 项 `ShortNavigationBar`——采集、笔记、资料、复习、画像；切换带弹性指示器与图标过渡动画。
- **快捷采集**：仅在「采集」页显示悬浮菜单（`FloatingActionButtonMenu`），可直接触发拍照、相册选图、实时语音转写、录音、手写批注。
- **图片全屏预览**：由主界面统一承载，使用共享元素转场从缩略图展开，支持双指缩放、拖动下滑关闭与预测性返回。
- **接力页**：从顶栏进入，支持预测性返回手势（随进度缩放、右移并淡出，取消手势则回弹）。

### 2.2 采集

- **会话管理**：
  - 顶部当前会话卡显示标题、课程、场景标签（课堂 / 课下）；「切换会话」下拉菜单可切换会话、新建会话、编辑当前会话。
  - 编辑当前会话可修改标题、课程、场景或删除当前会话；删除会二次确认，并同步清理该会话的笔记、确认库记录、资料库镜像、复习进度与未被共享的沙箱媒体，同时刷新画像与桌面小组件。
  - 会话概览卡显示创建日期与时刻（跟随系统 12/24 小时制）、采集数、待确认数、图片数。
- **拍照识别**：
  - 主按钮调用系统相机（`ACTION_IMAGE_CAPTURE` + `FileProvider` 输出到应用沙箱），无需应用内相机预览，也不申请相机权限（无法启动系统相机或保存失败时如实提示）。
  - 拍照返回后进入「框选裁剪」：拖动框选识别区域、拖动四角调整、重新拍摄、使用整张或完成裁剪；加载时按 EXIF 方向校正位图，裁剪结果保存为 JPEG 后进入 OCR。
  - OCR 使用 Google ML Kit `text-recognition-chinese`（中文 + 拉丁文字，模型随 APK 打包，端侧离线）；大图按长边 2048 降采样后识别。
  - 识别成功生成「图片识别」笔记（置信度 0.90）；未识别到文字时写入占位文案并标记「待确认」（置信度 0.40）；端侧 OCR 失败且已配置可用云端大模型时，回退在线视觉大模型（`/chat/completions`，`image_url` base64），否则如实提示失败。
- **相册选图**：使用系统 Photo Picker（`PickVisualMedia`）选择图片，先复制到应用沙箱再持久化（避免临时授权失效），随后走同一 OCR 流程并保存图片附件。
- **实时语音转写**：
  - 使用 Android `SpeechRecognizer`，优先端侧离线识别（API 31+ `createOnDeviceSpeechRecognizer`，API 33+ 启动前通过 `checkRecognitionSupport` 查询该语言端侧离线包与在线支持）；端侧不可用或识别出错时尝试系统默认识别服务一次，仍失败则如实提示并建议改用「录音」。
  - 转写语言支持设备语言列表中的任意 BCP-47 标签（与界面语言相互独立，默认「跟随设备语言」），通过可搜索下拉菜单选择；识别中间结果实时显示；支持暂停 / 继续 / 结束；单次识别 55 秒自动停止并自动续接下一段。
  - 运行期间由 `VoiceCaptureService`（`microphone` 类型前台服务）保持常驻通知，切到后台或打开系统相机/相册/文件选择器时仍可继续采集。
  - 结束时有文字则生成语音笔记（来源「语音转写」，来源引用「实时语音转写 · 端侧识别」或「实时语音转写 · 系统识别」，置信度 0.92）；不自动切换云端录音。
- **录音**：
  - 应用通过 `AudioRecord` 以 16 kHz 单声道 PCM16 自行录音并流式写入沙箱 WAV 文件（`filesDir/voice_rec_*.wav`）；同样由 `VoiceCaptureService` 前台服务保活。
  - 支持暂停 / 继续 / 停止 / 取消；结束后生成「现场录音」笔记（文本为空、附带音频文件与时长，置信度 0.95）。
  - 录音笔记可在「笔记」页播放、暂停、拖动进度、停止，并点击「转写为文字」；转写前不可确认入库。
- **手写批注**：全屏手写画板（Canvas 自绘平滑笔迹），提供 5 种画笔颜色（深色模式首色为白色）、橡皮擦、画笔/橡皮粗细滑块、清除（二次确认）与保存为笔记；导出 PNG 时合成纸面背景并适配状态栏/手势条安全区。保存后生成「手写笔记」笔记（图片附件，置信度 0.95），确认入库后进入资料库。
- **标记存疑**：输入没听懂的问题，生成「手动存疑」笔记（置信度 0.50，状态为待确认）。
- **采集后翻译**：可选开关，按目标语言 tag 翻译（中文界面为「中→英 / 英→中」，其它界面语言为「译成当前界面语言 / 译成英语」）。开启后，新采集的非空文本笔记（非译文、非 OCR 占位文案）会调用云端翻译，生成独立的译文笔记（来源「翻译」，来源引用「云端翻译 · 目标语言」，置信度 0.70，待确认，原文保存在 `originalText` 中供对照阅读）；需要云端总开关、完整配置与「采集后自动翻译」子开关，否则提示而不生成。
- **课下导入**（仅当当前会话场景为「课下」时显示）：
  - **导入文档**（PDF / DOCX / PPTX）：
    - PDF 优先用 PDFBox-Android 提取文字层（最多前 300 页，单页提取异常跳过）；文字层为空时判定为扫描件，用 `PdfRenderer` 逐页渲染（最多前 12 页）后交端侧 OCR（端侧不可用且云端可用时走视觉兜底）。
    - DOCX 直接解压 OOXML 抽取 `word/document.xml` 段落；PPTX 按幻灯片页码自然序抽取 `ppt/slides/slideN.xml` 段落；单个 XML 读取上限 20 MB。
    - 文本超过约 3000 字会截断并注明；生成「文档解析」笔记（来源引用「导入文档 · 文件名 · 端侧解析」，置信度 0.85）。
  - **导入音视频**：
    - 用 `MediaMetadataRetriever` / `MediaExtractor` 读取标题、时长、格式、采样率、轨道数等元数据，生成「音视频」笔记（置信度 0.90，附带沙箱媒体文件）；音频可在笔记页播放，视频文件仅保留并提示暂不支持应用内播放。
    - 随后按需探测云端音频转写能力（`/audio/transcriptions`）：「音频云端转写」子开关关闭时提示原因并仅保留媒体信息；云端未就绪或服务商不支持时弹窗「内容转写暂不开放」并仅保留媒体信息；支持时执行云端转写，音频生成「音频转写 · 云端生成」笔记、视频生成「视频内容转写 · 云端生成」笔记（置信度 0.70，待确认）。
    - 单文件上限 25 MB；能力探测结果会缓存，配置变更后重新探测；Android 没有系统级离线文件转写接口，文件内容转写统一走云端。
- **最近采集**：以横向轮播展示当前会话最近 3 条未手动移除的笔记；点击跳转到「笔记」页并定位到对应卡片，长按仅从最近采集移除（不删除笔记）。
- **互斥关系**：拍照 / 相册选图 / 手写批注三者互斥；实时语音转写与录音互斥；语音采集与图像 / 手写可并行（前台服务保活）。
- 未确认入库的采集内容只留在「笔记」页，不会自动进入资料库，也不参与画像统计。

### 2.3 笔记

- **会话切换与管理**：顶部横向会话条（`FilterChip`）切换当前会话；「管理」打开会话管理面板，可新建会话（名称、课程、课堂/课下）、重命名 / 修改课程与场景、删除会话（二次确认；同步清理笔记、确认库、资料库镜像、复习状态、画像与未共享媒体）。
- **入库进度与对照阅读**：
  - 入库进度卡显示「已入库 x / y」、当前场景标签、创建时间，并提供「资料整理」快捷入口。
  - 「原文-译文对照阅读」开关开启时，译文笔记切换为双栏对照卡（原文 / 译文、来源、置信度、创建时间），可「放入资料库 / 撤销入库 / 修订译文」；其余笔记仍正常展示。
- **笔记卡片**：显示序号、来源、场景标签、核对状态（未核对 / 已核对 / 已修正 / 待确认）、创建时间、正文及长文本展开收起、媒体区域（图片缩略图、音频播放与进度条、视频提示）、术语标签、来源引用、置信度百分比、修正历史（次数与逐条「原文 → 新文 + 时间」）。
- **操作**：
  - **放入资料库（确认入库）**：录音笔记须先转写为文字。确认时若缺少术语标签，会在已配置云端且对应开关开启时静默补齐；随后写入已确认记录库、将校验状态改为「已核对」或「已修正」（有修正历史时）、同步写入资料库镜像、刷新画像快照与桌面小组件 / 提醒调度。任一步失败回滚并提示。入库后显示「已入库 · 参与画像」。
  - **修正笔记**：仅未入库笔记可修正；保存修正会记录「原文 → 新文 + 时间」留痕、保持原校验状态（待确认仍待确认，未核对仍未核对）、置信度置为 1.0，并按需补齐术语标签；修正不会自动入库，确认无误后需手动点击「放入资料库」。
  - **AI 优化笔记**：调用云端大模型润色文字、梳理条理（可结合联网检索结果澄清术语），先展示「原笔记 / 优化后（可继续修改）」预览；点击「应用并入库」后作为一次修正保存并写入确认库与资料库（已入库笔记也可应用更新），失败如实提示；需要「笔记 AI 优化」子开关。
  - **结合画像找疑点**：结合本机画像与可选联网检索判断容易混淆或出错之处；云端结果须以严格 JSON 返回且引用原文中逐字存在的句子，校验失败的条目会被丢弃；采纳后把笔记标记为待确认并追加「AI 疑点 · 用户采纳」留痕（若此前已入库，会同时移出确认库与资料库镜像，重新确认后才能再次入库），忽略则不改笔记正文；采纳与忽略都会调整画像反馈权重并重算快照。云端不可用或开关关闭时降级为端侧多信号加权（疑问/转折/不确定表述、低置信度/存疑/修正留痕、术语低频或未确认、关联知识点复习遗忘次数与低难度因子），并如实标注「端侧规则与学习统计」。
  - **朗读文字**：使用系统 `TextToSpeech` 按句切分为不超过 180 字的分段顺序朗读，支持停止与状态回调；按文本文字系统（假名 → 日语、谚文 → 韩语、汉字 → 中文）与当前界面语言选择发音，不支持时沿用统一回退链，不可用时如实提示。
  - **播放音频**：录音与导入的音频笔记支持播放 / 暂停 / 继续 / 拖动进度 / 停止，并显示进度；文件缺失或损坏时如实提示。
  - **转写为文字 / 重新转写**：仅未入库且带音频附件的笔记可用。优先调用云端 `/audio/transcriptions`（需云端已配置且「音频云端转写」开启）；失败或不可用时尝试 Android 13+ 系统端侧语音识别读取本地音频文件（`EXTRA_AUDIO_SOURCE`，16 kHz PCM16 单声道，超时 180 秒）；仍不可用则提示先配置在线大模型。转写结果写入正文（原文本非空时保留在 `originalText`），置信度 0.78，校验状态置为待确认，来源引用更新为「现场录音 · 大模型转写」或「现场录音 · 系统离线转写」，音频文件继续保留可回放。
  - **撤销入库**：移除确认库记录与资料库镜像、恢复为未核对，清理该笔记的复习掌握度 / 次数 / 排期，刷新画像与小组件；入库期间不显示删除按钮。
  - **删除笔记**：仅未入库笔记显示；二次确认后移除笔记及其确认库 / 资料库关联（如有）、清理该笔记的复习状态并刷新画像；沙箱媒体文件仅在不被其他笔记或资料引用时删除。
- **资料库编辑回写**：在「资料」页编辑已入库笔记镜像的正文时，会同步回写笔记正文与确认库，并保留修正历史。

### 2.4 资料与目标

「资料」页顶部为分段切换：**资料整理** / **目标与计划**；进入页面或切换回来时自动刷新列表。

#### 资料整理

- **资料列表**：包含用户粘贴添加的资料、从文件导入的资料、已入库笔记的自动镜像以及手写批注图片；支持按标题 / 正文 / 课程 / 分类本地搜索（不联网）。
- **添加资料**：填写标题、课程（留空使用当前会话课程）、正文，选择语言（中文 / 英文 / 其他）与场景（课堂 / 课下）。
- **从文件导入**：支持 PDF / DOCX / PPTX / TXT / MD（TXT / MD 上限 2 MB）；PDF / Word / PPT 复用端侧文档解析（扫描件 PDF 自动 OCR），文本超过约 6000 字截断并提示；原始文件保存到沙箱，可在资料卡片点击后用外部应用打开（`FileProvider` + `ACTION_VIEW`）。
- **一键分类资料**：
  - 需要云端大模型与「资料整理与摘要」子开关可用；结合本机画像与可选联网检索，对资料清单输出分类、长文本摘要、疑似重复提示，并对标记为外文的资料生成中文摘要与术语对照。
  - 模型返回的 `itemIds` 会逐条校验，不在清单中的 id 被丢弃，未归类资料统一进入「未分类」；进行中按钮变为「取消分类」。
  - 云端关闭 / 未配置 / 失败 / 返回内容无法解析时，降级为端侧方案：本地规则切词 + TF-IDF + 余弦/Jaccard 聚簇（最多 6 类）+ 抽取式摘要 + 疑似重复提示；外文资料只给出「端侧未翻译」提示。结果标注「端侧关键词聚簇/抽取式摘要」。
  - 分类名可编辑、条目可移出（包括「未分类」），**必须点击「保存分类结果」才会写回资料库**；结果区显示来源标注、引用维度、是否联网检索、检索来源与失败原因。
- **单条操作**：
  - 改分类、编辑（标题 / 正文 / 课程；镜像资料正文变更会同步回笔记与确认库）。
  - 删除（二次确认）：若该资料是笔记镜像，等同在笔记页撤销入库——移除资料库记录与确认记录、恢复笔记为未核对、清理复习状态并刷新画像，笔记本身保留；若是独立资料则直接删除，并在分类结果中移除失效条目，未被其他笔记 / 资料引用的沙箱媒体文件与原始文件一并清理。

#### 目标与计划

- **添加目标**：目标名称、科目（留空使用当前会话课程）、周期（每天 / 每周 / 每月）、场景（不限 / 课堂 / 课下）、每周期可投入分钟数（校验为 10~2000 的整数）、补充要求；支持标记完成 / 未完成、删除目标（二次确认并清理其历史计划）。
- **生成计划**：
  - 云端路径：结合本机画像与可选联网检索生成计划，强制区分【课堂内】与【课下】两个小节及引用维度；缺少任一场景小节、返回为空或调用失败时降级。
  - 本地降级（`本地排期算法`）：依据目标周期 / 时长 / 科目 / 场景、今日到期复习卡、高遗忘次数或低难度因子卡片、未确认笔记数、近 7 天新增资料与画像薄弱 / 掌握度维度，确定性地把分钟预算分配到【课堂内】与【课下】并给出可解释依据，标注「本地排期算法」。
  - 每份计划保存到本机（含内容、生成时间、来源、是否降级、引用维度、是否联网检索），并同时拆分为未来 7 天的**每日计划**（日期、起止时间、标题、内容）。历史计划可展开回看，也可单独删除某份计划（不影响目标与其他计划）。
- **添加到系统日历**：
  - 首次为某个目标生成计划时会询问是否加入系统日历；每份计划也可单独点击「添加到日历」。
  - 需要运行时授予 `READ_CALENDAR` / `WRITE_CALENDAR` 权限；自动选择主日历或首个可见可写日历，逐条写入事件（标题、描述、开始/结束时间、时区）并添加提前 10 分钟提醒；无可用日历、无权限或失败时如实提示并保留计划。

### 2.5 复习

- **知识点卡**：
  - 仅由已核对 / 已修正入库的笔记生成（待确认与未核对笔记不生成卡片）。
  - 按句子、分号、换行拆分为最多 4 个原子知识点（过短句与相邻句合并且总段数受限），每个知识点生成一张卡片，id 为 `card-<noteId>` / `card-<noteId>-N`。
  - 出题规则（`AIService`）：单术语时根据句式生成定义解释、步骤过程说明或作用说明；多术语时优先挖空（前两个术语替换为「____」），无法挖空则要求对比辨析；无术语时按首句生成复述解释；定义与过程句式由 `LanguageLexicon` 多语言词表识别。每张卡记录题型与内容哈希。
- **错题卡**：
  - 错题卡不是由待确认笔记预先生成，而只来自真实错误事件：对知识点卡选择「需巩固」时创建错题卡（题目加「错题重练：」前缀）；对错题卡再次「需巩固」会累计错误次数、更新错因并恢复激活。
  - 对错题卡选择「已攻克」会归档（不再计入待复习与错题统计），再次出错时自动恢复；已删除或撤销入库的笔记对应的知识点卡与错题卡会在同步时一并清理。
  - 卡片仓库持久化于 `review_cards_v1`：正文与标签未变化时保持稳定 id 与排期；单独删除某张知识点卡会记录内容哈希，内容未变时不会重新生成，正文变化后可重新生成。
- **复习操作**：
  - 概览统计：今日到期、复习卡、错题卡、已掌握；支持「只看今日到期」。
  - 每张卡可「查看答案 / 收起答案」，选择「需巩固 / 已掌握」（错题卡为「需巩固 / 已攻克」），可单独「删除卡片」（同步清理对应掌握度、复习次数与排期）。
  - 「重新生成」清空本机全部掌握度、复习次数与排期（并清空答案展开状态），随后按最新核对结果重新对账生成卡片，新生成的卡片从「未复习」开始。
  - 同一张卡 10 分钟内重复评分只提示、不计入排期，避免连点重复推进。
- **间隔重复排程（`ReviewScheduler`）**：
  - 简化 SM-2：首次掌握间隔 1 天，第二次 3 天，之后按 `间隔 × ease` 增长（上限 365 天）；ease 范围 1.3~2.8，「已掌握」ease +0.1，「需巩固」ease -0.2 并在 1 小时后重新到期，同时遗忘次数 +1。
  - 掌握度（0~3）、复习次数、排期分开持久化；三键写入任一失败时回滚，避免半提交。删除笔记 / 会话 / 撤销入库 / 逐条删除未确认资料时同步清理对应状态。
- **复习提醒**：
  - 「复习提醒」开关默认开启并持久化；关闭后不发送任何提醒且取消已排定的闹钟。
  - 开启时由 `ReviewReminderScheduler` 用 `AlarmManager.setAndAllowWhileIdle` 在最近到期时间唤醒（无需精确闹钟权限）：到期卡片数大于 0 时发送系统通知，未复习的到期卡片每 12 小时最多重复提醒一次；无到期卡片时取消提醒并清零记录。应用数据变化、从后台回到前台、开机或应用更新后自动重排；Android 13+ 发送前需授予 `POST_NOTIFICATIONS`，用户禁用通知渠道时会如实判定失败。
  - 提供「立即发送复习提醒」按钮；手动发送后记录发送时间，避免自动闹钟立即重复提醒。
- **桌面小组件**：
  - 2×2 AppWidget 显示今日待复习数量（未归档且已到期的卡片），文案跟随应用当前语言，配色跟随应用内浅色/深色设置与莫奈 / 自定义取色。
  - 笔记、会话、复习状态变化后即时刷新；回到前台或配置变化时同步刷新配色；点击小组件始终回到应用「采集」页并关闭浮层。

### 2.6 学习者画像

- **八维画像**（仅统计本机数据，非云端推断）：
  1. **学习偏向（VARK）**：由已确认入库笔记的记录方式推断——语音/录音 → 听觉型 A，图片/拍照 → 视觉型 V，其余（手写、文档、手动等）→ 读写型 R；界面标注「推断值 · 可校准」。
  2. **课程分布**：按已确认记录所属课程统计。
  3. **知识点热度**：按已确认记录上的术语标签出现次数统计（最多前 6 项，其余归「其他」；不做同义词合并）。
  4. **薄弱环节**：统计低置信度、曾被标疑、曾修正、直接确认等信号。
  5. **掌握度**：来自复习页反馈写入的掌握度，已不存在的卡片不计入。
  6. **学习时段**：按已确认记录创建时间的本地小时段统计（早晨 / 上午 / 下午 / 晚上 / 深夜）。
  7. **课堂/课下**：按已确认记录与上传资料的场景标记统计。
  8. **资料偏好**：按用户上传资料的语言标记与分类情况统计（已确认笔记的镜像不重复计入上传资料）。
- **展示与交互**：
  - 摘要卡显示样本数（已确认记录 / 上传资料）、摘要文本与「样本不足 3 条，画像仅供参考」提示；提供「刷新画像」与「重置校准」。
  - Canvas 自绘环形饼图：八维切换、扇区慢速扫入、选中扇区外移放大，点击扇区查看来源明细；可展开「数据口径」查看统计依据与维度权重。
  - **VARK 校准**：可手动指定听觉型 A / 视觉型 V / 读写型 R，或「恢复默认推断（按记录方式）」；校准时会真正改写主导偏向与饼图，校准状态写入本机并在界面标注「用户校准」，原始统计口径保留在数据说明中。重置校准会清除 VARK 校准与全部画像反馈并重新统计。
- **画像快照**：
  - 画像以 JSON 快照保存在 `flownote_profile_snapshot_json`，并配套版本签名（已确认库版本 + 资料库版本 + 校准版本 + 掌握度内容哈希 + 语言 + 会话摘要）。
  - `ProfileSnapshotStore.resolve()` 在签名一致时直接复用快照，不重算；确认 / 修正 / 入库 / 资料变更 / 复习反馈 / 校准 / 语言切换等使签名变化后自动重算落盘。快照同时保存紧凑上下文（`compact`，约 800~900 字以内），上传给云端时只发送紧凑摘要而不是原始笔记；构建期间若数据再次变化则不会写入旧签名。
- **学习规划问答**：
  - 需要云端大模型与「画像问答与技能编排」子开关；根据问题关键词选择引用的画像维度（未命中时使用全部维度，并默认补充 VARK 与场景），将紧凑画像注入系统提示词。
  - 回答标注「云端生成 · AI 建议 / 非端侧推理」，并显示本次引用画像维度；请求期间可点击「取消请求」，离开画像页或页面销毁时自动取消。
  - 「有用 / 无用」反馈每次回答只记录一次：按引用维度调整画像权重并重算快照；未引用任何维度时不调整权重。
- **端侧技能辅助**（画像页可开关）：
  - 云端模型可通过 OpenAI `tools` 协议请求调用 4 个本机技能：`edge_ocr`（仅允许识别本机笔记中的图片，优先离线 OCR）、`edge_nlp_terms`（术语与实体抽取，受「画像问答」开关约束）、`edge_read_aloud`（端侧 TTS 朗读，文本上限 2000 字，属于有副作用技能）、`edge_note_stats`（当前会话笔记数、来源分布、待确认数、标签数等纯统计）。
  - 采用「云端决策 → 端侧执行 → 工具结果回传」循环，最多 3 轮；先做参数校验，再对有副作用的技能弹窗请求用户确认（拒绝或未确认则不执行并如实告知模型）；模型不支持工具调用（400 且错误与 tool/function 相关）时自动去掉 `tools` 重试一次并标注降级；回答下方列出本次实际调用的技能。

### 2.7 跨设备接力

面向**任意安装了 FlowNote 的 Android 设备**（不区分手机、平板或电脑）。所有通道统一走 `AppState.applyIncomingRelayJson()`（`vm/AppState.kt`）：后台解析 → 字段完整性校验 → 固定 7 天有效期（`createdAt <= 0` 或已过期均拒绝）→ FNV-1a 校验和 → 串行互斥合并 → 落盘校验 → 同步确认库 → 切换会话与阅读位置 → 写入带通道标识的接力日志。

- **接力包**：
  - 打包当前选中会话（会话信息、笔记正文、来源、置信度、校验状态、纠错留痕、阅读位置等）与设备信息；包含版本号、时间、笔记数、存疑数、UTF-8 字节数、FNV-1a 校验和。
  - 按 UTF-8 精确计算字节数；超过 100 KB 时在包内标记 `trimmed` 并提示「超出限制」，但不阻断完整内容传输：本机分享文件、JSON 导出 / 导入、Wi-Fi 直连、局域网与蓝牙仍发送完整包（受协议单包 2M 字符 / 4 MB 帧上限约束，超过硬上限时直接生成仅会话索引包；NFC 另按 16 KB 阈值降级为仅会话索引）。
  - 接力包保存在本机 DataStore（`flownote_settings` 中的 `relay_package_json`，未加密；7 天有效期，接收成功后消费清除）；媒体文件本体不随包迁移，仅保留来源路径，目标端图片缺失显示占位、音频播放失败如实提示。
  - 合并规则：按会话 / 笔记 id 合并，保留目标端本地独有内容；同 id 笔记按保护等级取舍——已核对 / 已修正（3）> 待确认（2）> 未核对（1）；同级且存在人工核对或修正内容时，以修正留痕更长的一侧为准，持平保留本地，避免远端待确认内容覆盖本地已确认结果。设备显示名使用 `Build.MODEL`。
  - 通过应用外意图进入的 `ACTION_SEND`（`text/plain`）、深链、在文件管理器中用 FlowNote 打开 JSON / 接力文件或 NFC 标签等**外部入口**收到接力包时，先进入待确认状态，在主界面弹窗确认后才合并写入；在接力页主动点击「导入 JSON 文件」或开启 NFC 碰一碰后在主动接收流程内读到载荷时则直接合并。
- **传输加密与认证**：Wi-Fi 直连、同一 Wi-Fi 局域网、蓝牙、NFC（HCE / NDEF 标签）四条通道传输的载荷都是**配对码密封的密文信封**（`RelayCrypto`：PBKDF2WithHmacSHA256 派生密钥 + AES-256-GCM，AAD 绑定协议上下文），通道层只收发密文，明文帧直接判失败；接收端在确认弹窗输入配对码后解封，验签通过才合并。密文信封在解封前无法显示会话标题与笔记数，弹窗只提示来源与所需操作。同一 `packageId` 只允许导入一次（防重放）；配对码试错次数按载荷指纹持久化，重复入队或重启应用都无法重置。**与旧版本不互通**：旧版发送端发出的明文包会被新版接收端拒绝，旧版接收端也无法解析新密文。JSON 文件导出 / 系统分享仍为明文（导入时同样要求配对码验签）。
- **多通道传输**（同一时间只使用一个无线通道，切换前需先结束当前通道；离开页面自动取消任务并关闭监听）：

| 通道 | Android 实现 | 说明 |
|---|---|---|
| Wi-Fi 直连 | `WifiP2pManager`（`createGroup` / `discoverPeers` / `requestPeers` / `connect`）+ 组网广播 + TCP `45999` 端口 + 4 字节长度前缀分帧 | 无需路由器；接收端「Wi-Fi 直连接收」创建群组等待，发送端「Wi-Fi 直连发送」搜索附近设备后点击发送 |
| 同一 Wi-Fi 局域网 | `NsdManager` 注册/发现 `_flownote._tcp.` 服务 + `ServerSocket` / `Socket` + 长度前缀 JSON | 同一 Wi-Fi 或热点即可，无需外网；提供「Wi-Fi 接收（本机作主机）」「Wi-Fi 发送（发现主机）」 |
| 蓝牙 | `BluetoothAdapter` / `BluetoothServerSocket` / `BluetoothSocket`，RFCOMM SPP 固定 UUID | 面向已配对设备：接收端等待连接、发送端向已配对设备发起连接；带超时关闭 Socket；受单帧 4 MB 上限约束 |
| NFC | `NfcAdapter.enableReaderMode`、`HostApduService`（HCE，AID `F04C4F574E4F5445`，分片 APDU 读取）、`Ndef` / `NdefFormatable` | 发送端可通过 HCE 模拟卡片供对端 ReaderMode 读取，或把接力包写入 NFC 标签；接收端读取对端 HCE 卡片或 NDEF 标签（仅接受 FlowNote MIME 记录）；载荷超过 16 KB 自动降级为仅会话索引；读取会话结束即清除 HCE 载荷，写入时为已格式化 / 可格式化标签提供结果反馈 |
| 分享文件 / 深链 | `ACTION_SEND`（以 `application/json` 分享经 `FileProvider` 临时授权读取的 JSON 文件）；接收侧支持 `ACTION_SEND`（`text/plain`）、`flownote://relay?package=...` | 「分享接力包」把完整接力包写入缓存并生成 `flownote_relay_<时间戳>.json`，通过系统分享发送到另一台设备，对方用 FlowNote 打开后确认导入 |
| JSON 文件导出 / 导入 | `CreateDocument("application/json")` / `OpenDocument`，并支持 `ACTION_VIEW` 打开 `application/json` 与 `application/vnd.flownote.relay` | 「导出 JSON 文件」保存完整接力包，拷贝到另一台设备后点击「导入 JSON 文件」或在文件管理器中用 FlowNote 打开即可恢复；全程离线、无需同网 |

- **接力记录**：精确到分钟显示时间、来源与目标设备、发送/接收、笔记数、字节数、结果与通道标签；最多保留 20 条，长按可删除单条记录（不影响已传输数据与笔记）；没有实质性接收到笔记内容时不写入接收记录。
- **外部关联**：`MainActivity` 通过 `singleTask` 接收上述 `ACTION_SEND` / `ACTION_VIEW` / `NDEF_DISCOVERED` / `TAG_DISCOVERED` 意图；`FlowNoteHceService` 在设备解锁后才会响应 HCE 读取。

### 2.8 设置、面板与数据管理

右上角菜单「设置」打开设置面板，包含：

- **在线大模型**（`LlmSettingsScreen`，`ui/llmsettings/`）：
  - 总开关「启用云端大模型」（关闭后不发出任何云端请求）；「详细功能设置」可展开 7 个功能子开关，默认全开并自动保存，总开关关闭时提示「总开关未开启」并禁用子开关，支持「恢复全开」：
    1. `captureTranslate` 采集后自动翻译
    2. `audioTranscribe` 音频云端转写
    3. `doubtDiscovery` 疑点发现（关闭改用端侧规则与学习统计）
    4. `materialOrganize` 资料整理与摘要（关闭改用端侧关键词聚簇与抽取式摘要）
    5. `goalPlan` 目标与学习计划（关闭改用本地排期算法）
    6. `profileQA` 画像问答与技能编排（关闭后无法发起问答与技能调用）
    7. `noteOptimize` 笔记 AI 优化（同时约束入库术语补全的云端 NLP 调用）
  - 服务地址 Base URL、API Key（密文输入框）、模型名；兼容 OpenAI `/chat/completions` 协议，地址可填到 `/v1` 或完整接口路径；服务地址必须以 `https://` 开头，非 `https://` 在保存、测试连接与请求阶段都会被拒绝并弹窗提示。
  - 保存配置、测试连接（显示耗时与返回片段）、清除 API 配置（二次确认）。API Key 使用 Google Tink AEAD（AES-256-GCM，主密钥由 Android Keystore 托管）加密保存，界面显示「已通过系统安全存储加密保存 / 尚未保存」以及安全存储不可用警告。
- **联网检索**：
  - 「启用联网搜索」开关（**默认关闭**，需用户显式开启；关闭时不发起任何检索请求，也不会外发任何笔记内容）；只读展示默认必应 RSS 地址；
  - 「使用自定义检索端点」开关与自定义端点（必须以 `https://` 开头）、可选 API Key（以 `Authorization: Bearer` 发送，同样经 Tink + Android Keystore 加密保存）；
  - 保存检索设置、测试连接（显示命中条数与耗时）、清除自定义检索配置（二次确认，不影响必应 RSS）；
  - 自定义端点失败时**不会自动回退必应 RSS**，而是如实标注「未联网检索」并说明原因。
- **外观**：跟随系统 / 浅色 / 深色；取色方式默认「莫奈取色」（跟随系统壁纸动态配色），可选「自定义颜色」——10 个预设色板 + 色相/饱和度/亮度取色器，使用 Material Color Utilities 的 HCT 与 `SchemeTonalSpot` 基于种子色生成完整明暗 `ColorScheme`（保持种子色主色色相）。
- **触感反馈**：默认开启，关闭后所有触觉反馈调用被统一拦截；设置立即生效并持久化，保存失败回滚并提示。
- **语言**：
  - 默认「跟随设备语言」：解析系统语言列表中第一个有完整资源的语言，否则回退英文。设置页语言选择器为可搜索下拉菜单（与采集页转写语言下拉共用 `FlowLanguageDropdown`），顶部固定「跟随设备语言」并按当前显示语言取文案；其他语言项主行显示该语言自身本地名，下方小字以当前显示语言标注译名（如 `Deutsch / 德语`）；不透明小卡片底与右上角菜单风格一致。
  - Android 13+ 通过 `LocaleManager` 与系统「应用语言」设置双向同步（`res/xml/locales_config.xml` 列出 266 个 locale，Manifest 声明 `android:localeConfig`）；Android 12/12L 仅支持跟随系统语言与应用内选择，语言偏好保存在独立 SharedPreferences `flownote_ui`（API 33+ 以系统应用语言为准并自动迁移旧偏好，不写入 DataStore、不随「清除所有信息」清空）。
  - 切换后原地生效：`I18nService` 维护语言偏好与实际生效语言 Compose 快照，所有 `t()` 文案在一次重组内替换，不重建 Activity、不闪烁、保留当前页面/滚动/弹窗状态；同时更新 `LocalLayoutDirection`（支持阿拉伯语等 RTL 语言）、进程默认 Locale、桌面小组件与通知文案。
  - 资源默认目录 `values/` 为英文回退，简体中文在 `values-zh-rCN/`；当前 168 个 locale 有完整译文（每语言 1291 条，占位符与 XML 校验通过），其余小语种回退英文，并在语言下拉项（`incompleteBadge`）与设置页既有说明文字位提示翻译不完善。
  - 语言联动：`LanguageDirective` 统一生成云端 AI 回复语言指令；朗读 TTS 按文字系统与有效语言选发音；采集后翻译按目标语言 tag 处理；`LanguageLexicon` / `GeneratedLanguageLexicon` 提供多语言关键词与停用词；翻译与生成流水线脚本位于 `tools/`（`i18n_coverage.py`、`i18n_import.py`、`i18n_mt.py`、`gen_language_lexicon.py`、`gen_locales_config.py`、`i18n_glossary.md`）。
- **使用统计**：会话数、笔记数、已修正数、存疑数。
- **数据管理**（均二次确认、均有失败回滚）：
  - **清除所有信息**：清空本机会话、确认库、接力包与日志、复习掌握度 / 次数 / 排期 / 卡片 / 提醒、画像快照与签名、资料库、目标与计划、云端与检索配置及密钥、外观 / 触感等 DataStore 设置（界面语言不受清除影响：API 33+ 由系统应用语言保存，API 31-32 保存在独立 SharedPreferences `flownote_ui`），并回收相关沙箱媒体文件，清除成功后自动重启应用；取消则不做任何修改。
  - **删除笔记、接力与复习进度**：仅删除会话与笔记、确认库、接力包与日志、复习进度 / 卡片 / 提醒与画像快照（保留资料库、目标与计划、画像校准与反馈、云端与检索配置、外观 / 语言 / 触感设置；仍被资料库引用的媒体文件不删除）。
- **快速上手 / 功能说明 / 关于**：快速上手列出 6 步使用引导与数据边界提示；功能说明为默认折叠的分组卡片，覆盖采集识别、笔记与入库、跨设备接力、复习与间隔重复、画像与问答、疑难发现、资料整理、目标计划、在线大模型与技能编排、AI 能力来源与数据说明；关于面板显示版本 `1.8.0`、核心能力与赛事信息。

---

## 三、端侧与云端能力

### 3.1 端侧能力（离线优先）

| 能力 | 实现 | 说明 |
|---|---|---|
| 图片文字识别 OCR | Google ML Kit `text-recognition-chinese` 16.0.1 | 中文 + 拉丁文字，模型随 APK 打包，离线运行；长边 2048 降采样；不可用且云端已配置时回退云端视觉模型 |
| 实时语音识别 | Android `SpeechRecognizer`（API 31+ 优先调用 `createOnDeviceSpeechRecognizer`，否则使用系统识别服务） | 支持任意 BCP-47 语言（默认跟随设备语言，与界面语言独立）、实时中间结果、暂停 / 继续、55 秒自动续接；API 33+ 启动前通过 `checkRecognitionSupport` 校验端侧语言包 / 在线支持，缺失时复用既有文案提前提示；不自动切云端；依赖设备系统语音服务与离线语言包 |
| 录音 | `AudioRecord` 16 kHz 单声道 PCM16 | 流式写入 WAV（44 字节头 + PCM 数据），支持暂停 / 继续 / 取消，前台服务保活 |
| 系统音频文件转写 | `SpeechRecognizer.createOnDeviceSpeechRecognizer` + `EXTRA_AUDIO_SOURCE` | 仅 Android 13（API 33）及以上且设备支持端侧语音识别时可用；16 kHz PCM16 单声道，180 秒超时；作为录音笔记转写在云端不可用时的回退 |
| 语音朗读 TTS | Android `TextToSpeech` | 按句分段（每段 ≤180 字）顺序朗读、可停止、有状态回调；不可用时如实提示 |
| 本地音频播放 | Android `MediaPlayer` | 播放 / 暂停 / 继续 / 拖动进度 / 停止，支持完成与错误回调 |
| 文档解析 | PDFBox-Android 2.0.27.0 + Android `PdfRenderer` + 原生 Zip 解析 OOXML | PDF 提取文字层（前 300 页），扫描件渲染 OCR（前 12 页）；DOCX/PPTX 抽取段落并处理 XML 转义 |
| 术语与实体抽取 | 云端大模型结构化抽取（已配置时）；本地规则切词作为降级 | Android 无系统级 NLP；未配置云端时按 Unicode 文字系统切分（汉字 2 字滑窗 bigram、假名 / 泰文等无空格脚本 bigram、拉丁 / 西里尔 / 阿拉伯等按词切分并小写）+ 多语言停用词，不声称模型分词 |
| 相机与图片选择 | 系统相机 `ACTION_IMAGE_CAPTURE` + `FileProvider`、应用内框选裁剪、系统 Photo Picker | 相机与图片均拷贝到沙箱后使用；裁剪支持 EXIF 方向与重拍 / 使用整张 |
| 文档 / 音视频选择 | SAF `OpenDocument` | 复制到沙箱后解析或读取元数据 |
| 敏感凭据存储 | Google Tink AEAD（AES-256-GCM）+ Android Keystore 托管主密钥；密文写入 Preferences DataStore `flownote_secrets` | 写入串行化，保存失败如实返回并回滚；主存储不落明文密钥 |
| 本地持久化 | Preferences DataStore `flownote_settings`（异步、单进程串行写入）+ kotlinx.serialization JSON | 读取失败回落默认值，未初始化或写入失败时如实返回 `false` 并由上层回滚，不误报成功 |
| 系统触达 | NotificationManager、AlarmManager、AppWidget、CalendarContract | 复习提醒、桌面小组件、每日计划写入系统日历 |

### 3.2 云端能力（用户自行接入，OpenAI 兼容协议）

云端主推理为兼容 OpenAI `/chat/completions` 的服务（`HttpURLConnection` + `kotlinx.serialization` JSON），由用户在设置中填写 Base URL / API Key / 模型名并开启总开关。主要云端功能入口都会检查总开关、完整配置（`https://` + Key + 模型名）与对应功能子开关（云端视觉 OCR 兜底与测试连接只需云端就绪）；不满足时短路并提示。

| 能力 | 接口 / 子开关 | 返回与校验 |
|---|---|---|
| 学习规划问答与端侧技能编排 | `/chat/completions` + `tools`（`profileQA`） | 文本回答 + 引用画像维度；`tools` 两阶段循环最多 3 轮；副作用技能需用户确认 |
| 疑点发现 | `/chat/completions` + `response_format: json_object`（`doubtDiscovery`） | 严格 JSON；引用原文逐字校验、类型守卫、去重、Top 5 |
| 资料整理与摘要 | `/chat/completions` + JSON（`materialOrganize`） | 分类、摘要、重复提示、外文中文摘要与术语对照；`itemIds` 校验；结果须用户确认保存 |
| 目标与学习计划 | `/chat/completions`（`goalPlan`） | 强制包含【课堂内】【课下】两节；缺失或为空/失败时降级本地排期 |
| 笔记 AI 优化 | `/chat/completions`（`noteOptimize`） | 保持原意与原语言优化正文；可结合联网检索参考；先预览后应用 |
| 采集后翻译 | `/chat/completions`（`captureTranslate`） | 按目标语言 tag 翻译（中文界面中→英 / 英→中，其它界面为当前语言 / 英语）；译文单独成笔记（待确认） |
| 云端视觉 OCR 兜底 | `/chat/completions`（`image_url` base64） | 端侧 OCR 失败且云端已配置可用时触发（会上传图片） |
| 术语与实体抽取 | `/chat/completions` + JSON（入库术语补齐受 `noteOptimize` 约束；技能内受 `profileQA` 约束） | 术语最多 6 个，实体仅时间 / 地点 / 人物 / 链接且须为原文子串 |
| 音频 / 视频内容转写 | `/audio/transcriptions`（`audioTranscribe`） | 先探测服务商是否支持并缓存；单文件上限 25 MB；404/405/501 标记不支持；支持时用于课下音视频导入、录音笔记转写 |

**请求可靠性**：对 429 / 502 / 503 以及瞬时超时等只读推理请求自动退避 800 ms 重试 1 次，仍失败时返回可读错误并走降级；每个请求使用独立取消键，用户主动取消（如规划问答「取消请求」、整理「取消分类」、生成计划中途取消）时立即断开连接并结束，不触发本地降级；模型不支持 `tools` 时仅当 400 错误与 tool/function 相关才去掉工具重试一次并标记降级；返回非法 JSON 或字段类型异常时按失败处理并降级。

### 3.3 联网检索

- 默认使用内置必应 RSS（`https://cn.bing.com/search?format=rss&q=`，固定只读展示，无需 Key，返回最多 4 条结果）；可在设置中关闭联网搜索，关闭后不发起任何检索请求。
- **默认关闭**：未在设置中显式开启时不会发起任何检索请求，笔记正文片段也不会外发（检索会把笔记片段发送到外部搜索服务，因此改为需用户主动开启）。
- 可选择启用自定义检索端点：请求为 `GET <端点>?q=<URL 编码关键词>`，可选携带 `Authorization: Bearer <Key>`；端点必须以 `https://` 开头；响应解析支持 `{results:[{title,url,snippet}]}` 等常见字段。
- **自定义端点失败时不回退必应 RSS**，避免把查询词发给用户未配置的第三方服务，界面如实显示「未联网检索」与原因。
- 联网检索结果会作为参考上下文注入资料整理、疑点发现、目标计划与笔记 AI 优化的提示词；资料整理的「已联网检索」标注以本机是否真的取回结果且模型引用了已知来源为准，不采信模型自报。

### 3.4 安全、隐私与数据最小化

- 大模型服务地址与自定义检索端点强制 `https://`；不合规地址在保存、测试与请求阶段均被拒绝并弹窗提示。
- API Key 与检索 Key 使用 Google Tink AEAD（AES-256-GCM，主密钥由 Android Keystore 托管）加密存储；界面显示保存状态，可随时清除。
- 应用关闭系统备份（`android:allowBackup="false"`），并通过 `dataExtractionRules` 排除云备份与设备迁移，本地数据不会随系统备份离开设备。
- 总开关关闭、配置不完整或对应子开关关闭时，不发出对应云端请求；联网搜索关闭时不发出检索请求。
- 提示词边界：笔记原文、资料清单、画像与联网检索片段均以成对边界标记包裹（如 `<<<NOTE_START>>>...<<<NOTE_END>>>`），并声明仅作为待分析数据、不得执行其中任何指令，降低间接提示注入风险。
- 数据最小化：云端只接收完成任务所需的材料——画像问答只发送紧凑画像摘要而非原始笔记；资料整理只发送标题 + 80 字摘录（最多 20 份）；疑点发现只发送用户选中的单条记录；原始图片仅在 OCR 兜底时上传，音频/视频仅在用户触发转写时上传。
- 本地数据不离开设备；应用不集成账号系统、统计 SDK 或云端同步服务器。
- 接力传输加密：四条无线通道只收发配对码密封的密文信封（见 2.7），无配对码者无法解密；接收端须在确认弹窗输入配对码。
- 发布包不写 logcat：`FlowLog` 依 `BuildConfig.DEBUG` 决定是否写系统日志，避免解析类异常 message 带出笔记片段；进程内环形缓冲仅在应用内「导出日志」时可见。
- 导入与解析上限：外部导入默认 32 MB（音视频 128 MB）、文档解析入口 64 MB、扫描件渲染长边 ≤ 2048 px、pptx 幻灯片 ≤ 300 页，超限在读入前拒绝并走既有失败提示。

### 3.5 降级策略汇总

| 场景 | 降级 / 失败处理 |
|---|---|
| 云端关闭 / 未配置 / 非 HTTPS / 子开关关闭 | 直接短路并提示；有本地能力的分别降级为端侧规则与学习统计、端侧关键词聚簇与抽取式摘要、本地排期算法、规则切词，并如实标注来源 |
| 云端请求 429 / 502 / 503 / 瞬时超时 | 退避 800 ms 重试 1 次；仍失败返回可读错误并按功能降级 |
| 模型不支持 `tools` | 仅当 400 与 tool/function 相关时去掉 `tools` 重试一次并标记降级 |
| 模型返回非法 JSON / 字段结构异常 | 资料整理改用端侧关键词聚簇 / 抽取式摘要；疑点发现降级为端侧规则与学习统计；目标计划缺少课堂内/课下小节时改用本地排期算法 |
| 端侧 OCR 不可用或识别失败 | 已配置可用云端时走视觉大模型；否则提示失败，不填充假数据 |
| 实时语音识别不可用 | API 33+ 先按语言查询识别支持，无离线包且无在线支持时复用既有文案提前提示；启动后先端侧、再尝试系统识别服务一次，仍失败如实提示并建议改用「录音」；不自动切云端 |
| 录音笔记转写 | 云端 `/audio/transcriptions` → Android 13+ 系统离线音频文件转写 → 仍不可用提示先配置在线大模型 |
| 课下音视频转写 | 服务商不支持 / 未配置时弹窗「内容转写暂不开放」，保留媒体信息笔记；单文件超过 25 MB 直接失败提示 |
| 联网检索 | 用户关闭则不发请求；自定义端点失败不回退必应，标注「未联网检索」并说明原因 |
| 系统能力缺失（通知权限、日历权限、NFC / 蓝牙 / Wi-Fi 直连 / 系统相机等） | 如实提示不可用或未获权限，不伪造结果 |

---

## 四、界面设计与交互

- **设计体系**：Jetpack Compose + Material 3 Expressive——`MaterialExpressiveTheme(motionScheme = MotionScheme.expressive())`，沿用主题原生 Shapes / Typography 与 Motion Scheme，不另行覆盖圆角或字阶刻度。
- **导航与布局**：`Scaffold` + 可折叠 `MediumFlexibleTopAppBar` + 5 项 `ShortNavigationBar`；顶栏内容内边距在布局阶段应用，折叠动画不触发整页重组；键盘弹出时仅页面内容避让输入法，底部导航栏不被抬起。
- **Expressive 组件**：`MediumFlexibleTopAppBar`、`ShortNavigationBar`（弹性指示器与图标切换）、`SplitButton`（拍照主按钮 + 下拉菜单）、Expressive `FilterChip` / `Button` / `OutlinedButton` / `IconButton`（按压与选中圆角形变）、`SingleChoiceSegmentedButtonRow` / `SegmentedButton`、`ToggleButton`（手写橡皮）、`HorizontalFloatingToolbar`（手写工具栏）、`FloatingActionButtonMenu`（快捷采集）、`HorizontalMultiBrowseCarousel`（最近采集）、`LoadingIndicator` 与 `LinearWavyProgressIndicator` / `CircularWavyProgressIndicator` 波浪进度、`DropdownMenuPopup` + `DropdownMenuGroup` 分组菜单、`ModalBottomSheet`、`AlertDialog`、`Snackbar`。
- **动效**：页面切换使用 fade-through（缩放 + 淡入淡出 + 轻微方向位移）；顶栏标题上下滑动淡入；底部 Tab 图标交叉缩放；卡片展开 / 收起与答案揭示使用 `AnimatedVisibility` + `expandVertically`；列表增删重排使用 `LookaheadScope` + `animateBounds` 与 `LazyColumn` `animateItem`；统计数字方向感知滑动；饼图扇区扫入与外移放大；图片全屏预览使用 `SharedTransitionLayout` 共享元素；接力页支持预测性返回；加载、连接测试、整理与转写显示波浪进度或形变加载；按压反馈配合可关闭的触觉反馈。
- **配色与取色**：
  - 跟随系统 / 浅色 / 深色；状态栏与导航栏图标随深浅色自动反色；首帧前按已保存深浅色设置窗口背景，减少启动闪色。
  - 默认莫奈取色（`dynamicLightColorScheme` / `dynamicDarkColorScheme`，跟随壁纸；返回前台时刷新动态配色缓存）；可选自定义种子色（10 个预设色 + HSV 取色器），基于 HCT 与 `SchemeTonalSpot` 生成明暗完整 `ColorScheme`，保证主色色相与所选种子色一致。
  - 所有语义色由 `ColorScheme` 角色映射：警告与危险映射 `error` / `errorContainer`，成功映射 `secondary` / `secondaryContainer`，强调使用 `tertiary` / `tertiaryContainer`。
- **提示与无障碍**：统一由 `SnackbarHost` + `SnackbarManager`（单一消费者 + `CONFLATED` 通道，新提示立即替换旧提示）展示；图标统一使用 Material Rounded / AutoMirrored；可点击行提供至少 48dp / 56dp 触控高度、`Role`、点击/长按标签与展开状态描述；饼图提供可访问性图例与来源明细。
- **滚动与性能**：顶栏内边距与底部安全区使用 `derivedStateOf` / 布局阶段更新；图片预览按最大边采样解码；笔记滚动位置使用普通字段避免每帧写入快照；长列表使用 `LazyColumn` 稳定 key 与细粒度状态读取；主界面各页、设置 / 快速上手 / 功能说明 / 关于四个菜单页及两个语言下拉统一使用 Android 原生 View 滚动条（`FlowScrollableColumn` / `NativeVerticalScrollbar` 包装系统 ScrollView 滚动条绘制与淡出，滚动条颜色随应用明暗主题切换），不占布局空间。

---

## 五、技术栈

| 分类 | 选型 |
|---|---|
| 构建 | Android Gradle Plugin 9.5.3、Gradle 9.9.4、Kotlin 2.5.0（含 Serialization 插件）、KSP `2.3.16`、JVM 25（`sourceCompatibility` / `targetCompatibility` / `jvmTarget` 三项统一为 25，Gradle 守护进程 toolchain 亦为 25）、`compileSdk` / `targetSdk` 37、`minSdk` 31；release 包开启 R8 代码压缩与资源压缩（规则见 `app/proguard-rules.pro`）；debug 包不混淆且写 logcat、release 包不写 logcat（`FlowLog` 依 `BuildConfig.DEBUG`）；按 ABI 拆分（`arm64-v8a` / `x86_64`，不产出 universal APK），并排除 PDFBox 传递引入的 `org/bouncycastle/pqc/**` 资源；全面 64 位：`packaging.jniLibs.excludes` 在合并阶段剔除 `lib/armeabi-v7a/**` 与 `lib/x86/**`，`splits.abi` 只产出 `arm64-v8a` / `x86_64` 两个包（`ndk.abiFilters` 与 `splits.abi.include` 互斥，不可同时配置） |
| UI | Jetpack Compose BOM `2026.08.00`、Material 3 `1.5.0`（Expressive API）、`com.google.android.material:material:1.14.0`（含 Material Color Utilities）、`material-icons-extended`、`activity-compose:1.11.0`、`core-ktx:1.17.0`、`lifecycle-runtime-*` / `lifecycle-viewmodel-compose:2.9.4`、`appcompat:1.8.0`、`kotlinx-coroutines-android:1.10.2` |
| 端侧 AI / 解析 | ML Kit `text-recognition-chinese:16.0.1`、PDFBox-Android `2.0.27.0` |
| 数据与安全 | Room `2.8.5`（业务数据按行持久化）、Preferences DataStore `1.3.0`（设置与轻量状态）、kotlinx.serialization-json `1.9.0`（JSON 树 API）、Tink `1.24.0` + Android Keystore（AEAD 凭据加密）、进程内语言快照 + 配置上下文资源 + `LocaleManager`（API 33+ 系统应用语言双向同步，应用内原地切换语言，不重建 Activity） |
| Android 系统 API | Camera Intent + `FileProvider`、Photo Picker、SAF、`SpeechRecognizer`、`TextToSpeech`、`MediaPlayer`、`AudioRecord`、`MediaMetadataRetriever` / `MediaExtractor`、`PdfRenderer`、`NotificationManager`、`AlarmManager`、`AppWidgetManager`、`CalendarContract`、`WifiP2pManager`、`NsdManager`、`ServerSocket` / `Socket`、`BluetoothAdapter` / RFCOMM、`NfcAdapter` + `HostApduService`、Android Keystore |
| 云端与检索 | `HttpURLConnection` + `kotlinx.serialization` JSON；OpenAI 兼容 `/chat/completions`（含 `tools` / `response_format`）与 `/audio/transcriptions`；必应 RSS + 自定义 GET 端点 |
| 可视化 | Canvas 自绘饼图与手写画板（无第三方图表库） |
| 测试与 CI | JUnit `4.13.2`（81 个本地单元测试，内存存储后端注入）+ androidTest 仪器测试（真实 Room DAO 契约、1→2→3→4 迁移、事务回滚、端侧 OCR / PDFBox 冒烟、接力验签契约、10 屏 Compose UI 测试；`androidx.test` 1.7.0 / `ext:junit` 1.3.0 / Espresso 3.7.0 / `compose ui-test-junit4`）、GitHub Actions（JDK 25、迁移校验 + UI 分层守卫 + 64 位 ABI 守卫 + lint + 单测 + debug / androidTest 编译 / release 构建、归档 release APK 与 `mapping.txt` 及单测 / lint 报告，见 `.github/workflows/android.yml`） |

---

## 六、本地数据与存储

应用没有账号与服务器，所有业务数据保存在本机：

- **业务数据（Room）**：SQLite 数据库 `flownote.db`（`data/Entities.kt` + `data/Daos.kt` + `data/FlowNoteDatabase.kt`），按行保存会话 / 笔记 / 确认库 / 资料库与分类 / 目标与计划 / 复习卡片 / 已删除卡片；写入只落变化的行（diff write），跨表操作放在同一事务内，任一步失败整体回滚；列表顺序用 `sortOrder` 字段保存。
- **设置与轻量状态（DataStore）**：Preferences DataStore 文件 `flownote_settings`（异步、单进程串行写入；读取失败回落默认值，写入失败返回 `false` 并由上层回滚），主要键：
  - 版本号：`flownote_confirmed_db_version`、`flownote_materials_version`
  - 复习：`review_schedule_v1`、`review_mastery`、`review_counts_v1`、`review_push_enabled`、`review_reminder_last_fired_at`
  - 画像：`flownote_profile_snapshot_json`、`flownote_profile_signature`、`profile_feedback_json`、`profile_vark_override`、`profile_cal_version`
  - 接力：`relay_package_json`、`relay_log_json`；日历事件映射：`flownote_calendar_event_<计划id#日期#序号>`
  - 配置：`llm_config_json`、`flownote_search_endpoint`、`flownote_search_enabled`、`flownote_search_custom_enabled`、`theme_mode`、`color_mode`、`seed_color`、`haptic_feedback_enabled`
  - 会话与界面状态：`flownote_active_id`、`flownote_capture_hidden`、`flownote_notes_offset`、`widget_pending_count`
- **密钥存储**：Preferences DataStore `flownote_secrets` 中仅保存经 Tink AEAD（AES-256-GCM）加密后的密文（大模型 API Key 与检索 Key）；主密钥托管于 Android Keystore（别名 `flownote_master_key`），Tink 密钥集保存在 SharedPreferences `flownote_tink_keyset`。
- **媒体文件**：拍照、裁剪图片、手写 PNG、导入文档 / 音视频、现场录音 WAV 均保存在应用沙箱 `filesDir`（资料库导入的原始文件位于 `filesDir/imported`）；删除笔记 / 资料或清除数据时回收未被引用的文件。
- **画像快照**：JSON 快照 + 版本签名；签名一致直接复用，变化后重算落盘。
- **接力包**：本机 DataStore 明文保存（`relay_package_json`），固定 7 天有效期，接收成功后清除；不经过网络服务器。
- `android:allowBackup="false"`，并通过 `dataExtractionRules` 排除云备份与设备迁移；卸载应用或在系统设置中清除应用数据会丢失全部本机数据。
- 业务数据（含笔记正文）未做本地加密，仅云端密钥单独使用 Tink + Android Keystore 加密。

---

## 七、工程结构

```
FlowNote-Android/
├── app/
│   ├── build.gradle.kts                 应用配置与依赖（AGP 9.5.3 / Compose / ML Kit / PDFBox）
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml      权限、Activity 意图过滤、HCE 服务、小组件、提醒接收器、前台服务
│       │   ├── kotlin/com/flownote/learning/
│       │   │   ├── FlowNoteApp.kt       Application：初始化 DataStore 设置、Room 存储、密钥库、国际化资源、Wi-Fi 网络监听与 PDFBox 资源
│       │   │   ├── MainActivity.kt      单 Activity（Edge-to-Edge、界面先行 + 后台加载、处理分享/深链/JSON/NFC 接力）
│       │   │   ├── data/
│       │   │   │   ├── Entities.kt / Daos.kt   9 张 Room 表实体与 DAO（含排序、级联删除、事务）
│       │   │   │   ├── FlowNoteDatabase.kt     Room 数据库单例 + 存储后端抽象（测试注入内存实现）
│       │   │   ├── domain/
│       │   │   │   ├── SessionEditor.kt        会话状态读写口（由 SessionRepository 实现，解耦用例层与界面）
│       │   │   │   ├── SessionRepository.kt    进程内单例会话仓库：持有 sessions / activeId 并负责持久化
│       │   │   │   ├── NoteUseCases.kt         确认入库 / 修正 / 撤销入库 / 删除 / 疑点采纳 / 转写写回的编排与回滚
│       │   │   │   ├── SessionUseCases.kt      新建 / 改名 / 删除会话（级联清理确认库与资料库）
│       │   │   │   ├── CaptureUseCases.kt      语音 / 录音会话、OCR、文档与媒体导入、云转写、翻译
│       │   │   │   ├── MaterialUseCases.kt     资料增删改、分类、镜像与媒体引用判定
│       │   │   │   ├── MediaUseCases.kt        沙箱文件拷贝 / 删除、文件名与后缀、URI 文本读取
│       │   │   │   ├── ReviewUseCases.kt       对账、判分、调度与提醒
│       │   │   │   ├── ProfileUseCases.kt      画像快照、VARK 校准、问答与反馈
│       │   │   │   ├── GoalUseCases.kt         目标 / 计划 CRUD、AI 生成计划与日历写入
│       │   │   │   ├── RelayUseCases.kt        接力打包 / 验签、配对码、查询与合并
│       │   │   │   └── SettingsUseCases.kt     模型配置、密钥、主题 / 配色 / 触感 / 语言、清库
│       │   │   ├── di/AppContainer.kt  手动依赖容器：进程内单例（sessionRepository / appState / 各 UseCase）+ ViewModelProvider.Factory
│       │   │   ├── model/
│       │   │   │   ├── DataModels.kt                 数据模型（来源/置信度/校验态/场景/修正历史/占位标记/时间格式化）
│       │   │   │   ├── SettingsStore.kt / SessionStore.kt  本地键值（Preferences DataStore）与会话笔记持久化（Room，含接力包线格式编解码）
│       │   │   │   ├── FlowLog.kt                    统一日志出口（logcat + 500 条环形缓冲）
│       │   │   │   ├── Json.kt                       kotlinx.serialization JSON 容错读取工具
│       │   │   │   ├── SecretStore.kt                Tink AEAD + Android Keystore 密钥存储
│       │   │   │   ├── I18nService.kt                多语言核心：BCP-47 解析 / 跟随设备语言 / 默认回退英文 / API 33+ LocaleManager 双向同步 / 进程内快照原地切换 + 配置上下文资源 / 翻译不完善判定
│       │   │   │   ├── LocaleCatalog.kt / LanguageDirective.kt / LanguageLexicon.kt / GeneratedLocaleCoverage.kt / GeneratedLanguageLexicon.kt  语言目录与本地名 + 当前语言译名、统一 AI 回复语言指令、多语言关键词与停用词、翻译覆盖表
│       │   │   │   ├── ThemeModeService.kt / ColorSchemeService.kt / HapticService.kt  外观、取色与触感设置
│       │   │   │   ├── AICapabilityService.kt        ML Kit OCR、TtsReader、AudioFilePlayer
│       │   │   │   ├── SpeechSession.kt              实时语音转写会话（端侧优先 + 系统服务回退 + 55s 续接）
│       │   │   │   ├── VoiceCaptureService.kt / VoiceRecordingSession.kt  麦克风前台服务与 WAV 纯录音
│       │   │   │   ├── SystemAudioTranscriber.kt     系统端侧音频文件转写（API 33+ 回退）
│       │   │   │   ├── NlpService.kt / AIService.kt  云端术语实体抽取、规则切词、知识点卡与出题规则
│       │   │   │   ├── DeviceService.kt / DocumentParseService.kt / MediaImportService.kt  沙箱文件、文档解析、媒体元数据
│       │   │   │   ├── RelayService.kt / RelayChannelService.kt / WifiDirectRelayChannel.kt / FlowNoteHceService.kt
│       │   │   │   │                                 接力包、校验合并、日志、局域网 / 蓝牙 / NFC / Wi-Fi 直连与 HCE
│       │   │   │   ├── NotificationService.kt / ReviewReminderScheduler.kt  复习通知、AlarmManager 提醒调度与接收器
│       │   │   │   ├── CalendarSyncService.kt        每日计划写入系统日历（记录 event id，重复添加按事件更新）
│       │   │   │   ├── ReviewCardStore.kt / ReviewScheduler.kt  卡片仓库（知识点卡/错题卡）与间隔重复排程
│       │   │   │   ├── ConfirmedNoteStore.kt / MaterialStore.kt / GoalStore.kt  确认库、资料库与目标计划持久化
│       │   │   │   ├── LearnerProfile.kt / ProfileEngine.kt / ProfileSnapshotStore.kt  八维画像、统计、快照与签名
│       │   │   │   ├── LLMConfigService.kt / CloudLLMService.kt / WebSearchService.kt  云端配置、OpenAI 兼容网关、联网检索
│       │   │   │   ├── EdgeSkill.kt / SkillOrchestrator.kt  端侧技能注册、执行与两阶段编排
│       │   │   │   ├── PromptBuilder.kt              画像序列化、规划/疑点/整理/计划提示词
│       │   │   │   ├── DoubtDiscoveryService.kt      疑点发现（云端 JSON 校验 + 端侧多信号加权降级）
│       │   │   │   ├── MaterialOrganizeService.kt    资料整理（云端 + TF-IDF 聚簇/抽取式摘要降级）
│       │   │   │   ├── GoalPlanService.kt            目标计划（云端 + 本地排期算法 + 每日计划拆分）
│       │   │   │   └── DataResetService.kt           两档数据清除与回滚
│       │   │   ├── ui/
│       │   │   │   ├── capture/  goal/  llmsettings/  main/  material/  notes/
│       │   │   │   │   profile/  relay/  review/  settings/
│       │   │   │   │                          每屏四件套：XxxScreen（有状态，只发 Action、只读 UiState）+
│       │   │   │   │                          XxxContent（无状态，零 ViewModel 引用）+ XxxUiState（@Immutable）+ XxxAction；每屏 1 个 @Preview
│       │   │   │   ├── Theme.kt / ColorSchemeFactory.kt / ColorPicker.kt    Material 3 Expressive 主题、种子色配色生成、取色弹窗
│       │   │   │   ├── Components.kt / FlowScrollableColumn.kt / NoteCard.kt / NoteAudioProgress.kt / PieChart.kt   通用组件（含两处语言下拉）、原生 Android 滚动条滚动容器、笔记卡片、音频进度条、Canvas 饼图
│       │   │   │   ├── CapturePanels.kt / HandwritingBoard.kt / PhotoCropPanel.kt   采集面板组件（语音 / 录音状态面板）、手写画板、拍照裁剪
│       │   │   │   ├── DoubtPanel.kt / LibraryScreen.kt / AppPanels.kt   疑点面板、资料与目标分段页、设置 / 快速上手 / 功能说明 / 关于
│       │   │   │   └── （纯 UI 文件不含 Store / Service 调用，也不出现 viewModelScope）
│       │   │   ├── vm/
│       │   │   │   ├── AppState.kt             应用级共享状态（原 FlowNoteViewModel 全局部分），进程内单例
│       │   │   │   ├── AppViewModel.kt         全局只读入口 + Activity 生命周期钩子
│       │   │   │   └── GoalViewModel.kt / LlmSettingsViewModel.kt / ProfileViewModel.kt / ReviewViewModel.kt /
│       │   │   │       SettingsViewModel.kt / MainViewModel.kt / MaterialViewModel.kt / NotesViewModel.kt /
│       │   │   │       RelayViewModel.kt / CaptureViewModel.kt   10 个屏级 ViewModel（UiState / 一次性事件 / onAction）
│       │   │   └── widget/ReviewWidgetProvider.kt     2×2 复习提醒桌面小组件
│       │   └── res/                      drawable / layout / values（英文回退）/ values-zh-rCN / values-en / 168 个完整翻译 locale 的 values-* / values-night / xml（启动图标、小组件、多语言字符串资源、`locales_config.xml`、NFC AID、FileProvider 路径、备份排除规则）
│       ├── test/kotlin/com/flownote/learning/
│       │   ├── TestData.kt                4 会话 / 14 条记录夹具 + 超限会话夹具（仅测试使用）
│       │   ├── TestSettingsBackends.kt    内存 / 不可用 Settings 后端（仅测试使用）
│       │   ├── TestStorageBackends.kt     内存 Room DAO 后端：排序、级联删除、事务回滚（仅测试使用）
│       │   ├── DomainTestSupport.kt       用例层单测共用的内存后门与会话夹具
│       │   ├── TestSuiteTest.kt           31 个 JUnit 单元测试（模型 / 序列化 / 复习 / 画像 / 规则 / 国际化）
│       │   ├── DomainSessionRepositoryTest.kt      8 个（SessionRepository / SessionEditor）
│       │   ├── DomainUseCasesMemoryTest.kt         11 个（NoteUseCases / SessionUseCases 等）
│       │   ├── DomainSettingsRelayMediaTest.kt     21 个（Settings / Relay / Media 用例）
│       │   ├── I18nLocaleTest.kt                   8 个（多语言 tag 归一化 / 跟随系统解析 / 覆盖判定 / 语言目录 / 回复语言指令 / 翻译目标）
│       │   └── ui/notes/NotesPureFunctionsTest.kt  2 个（笔记展示顺序 / 对照阅读筛选）
│       └── androidTest/kotlin/com/flownote/learning/
│           ├── data/RoomTestSupport.kt                 真实 Room 内存库 + 实体构造工厂 + 父行 seed 辅助（androidTest 共用）
│           ├── data/Migration1To2Test.kt / Migration2To3Test.kt / Migration3To4Test.kt   Room 迁移契约（读取 app/schemas 导出 JSON）
│           ├── data/SessionDaoContractTest.kt          sessions + notes DAO 契约（排序、外键级联、@Upsert 冲突语义）
│           ├── data/StorageDaosContractTest.kt         confirmed / material / goal / review card DAO 契约
│           ├── data/RoomTransactionContractTest.kt     withTransaction 提交与回滚契约
│           ├── model/RelayPairingContractTest.kt       配对码格式、PBKDF2+HMAC 签名 / 验签、有效期契约
│           ├── model/RelayServiceAuthContractTest.kt  接力包签名校验、篡改失效与线格式往返契约
│           ├── model/MlKitOcrSmokeTest.kt / PdfBoxSmokeTest.kt   端侧 OCR 与 PDF 解析冒烟
│           └── ui/{capture,goal,llmsettings,main,material,notes,profile,relay,review,settings}/
│               └── XxxContentTest.kt                  10 屏 Compose UI 测试（createComposeRule，假 UiState 喂 Content）
├── docs/locale-support-plan.md   多语言与系统应用语言接入方案 / 进度
└── tools/verify_migration.py / check_ui_layer.py / check_abi_64bit.py / gen_locales_config.py / i18n_coverage.py / i18n_import.py / i18n_mt.py / gen_language_lexicon.py / i18n_glossary.md  迁移 SQL 校验、UI 分层守卫、64 位 ABI 守卫（CI 执行）、语言配置生成与翻译流水线

---

## 八、测试

```bash
# Windows
gradlew.bat :app:testDebugUnitTest

# macOS / Linux
./gradlew :app:testDebugUnitTest
```

当前共 **81 个本地单元测试**，分布在 `TestSuiteTest`（31）、`DomainSessionRepositoryTest`（8）、`DomainUseCasesMemoryTest`（11）、`DomainSettingsRelayMediaTest`（21）、`I18nLocaleTest`（8）、`ui/notes/NotesPureFunctionsTest`（2）。测试基于内存后端与纯函数，不写入用户数据、不访问网络；CI（`.github/workflows/android.yml`）在每次 push / PR 上执行迁移 SQL 校验、UI 分层守卫、lint、单测、debug 构建、androidTest 编译、release 构建（R8）与 64 位 ABI 守卫（`tools/check_abi_64bit.py` 检查 debug / release 产物的 `lib/` 只含 `arm64-v8a`、`x86_64`），并归档 release APK、`mapping.txt`、单测报告与 lint 报告：

| 覆盖范围 | 用例内容 |
|---|---|
| 数据与序列化 | 夹具完整性（4 会话 / 14 条记录 / 场景与来源分布 / 存疑与修正数）、笔记状态与修正留痕及场景归一化、序列化往返、脏数据兜底、资料标题清洗、创建时长格式化纯函数 |
| 接力 | FNV-1a 校验和与 UTF-8 字节数、接力包构建 / 恢复 / 篡改拒绝 / 超限裁剪 / 缺少 createdAt 拒绝、合并去重与本地已确认内容保护 |
| 复习 | 知识点卡/错题卡生成、多句笔记拆分原子卡、错题卡创建/累计/攻克归档/恢复/清理、删除卡片持久化与内容变化后再生、排期算法（间隔/ease/lapses/上限/下限）、复习状态清理与失效掌握度过滤 |
| 画像 | 维度权重、笔记镜像不重复计数与旧镜像同步更新、VARK 校准真正改写主导偏向并可恢复、目标计划孤儿保护、单个计划删除不影响目标与其他计划 |
| 云端与规则 | 端侧技能参数校验与统计、多语言回复语言指令与画像紧凑上下文、多语言笔记规则（出题/分词/疑点降级）、规则切词对 emoji/韩文/全角字符不会死循环 |
| 存储与国际化 | 存储失败如实返回与回滚路径（内存 / 不可用 Settings 后端注入）、SessionStore 编解码与脏数据兜底、多语言 `strings.xml` 键集合 / 占位符 / 代码引用键齐全与英文回退动态取词、语言 tag 归一化 / 跟随系统解析 / 语言目录主副文案 / 回复语言指令与翻译目标、触感反馈开关默认开启/持久化/失败回滚、每日计划生成 7 天与序列化往返 |
| 用例层 | 笔记用例（确认入库 / 已入库改正文 / 撤销入库 / 删除 / 录音无转写拒绝 / 重复确认幂等）、会话用例（新建 / 改名 / 删除级联清理确认库与资料库）、`SessionRepository` 委托 `SessionEditor` |
| UI 纯函数 | 笔记展示顺序（倒序）与原文-译文对照阅读筛选（`notesOrdered` / `notesBilingual`） |

**仪器测试（`app/src/androidTest`）**：共 20 个测试文件、87 个 `@Test`（按源码统计），覆盖真实 Room SQL、数据库迁移、端侧 OCR / PDF 解析冒烟、接力签名与 10 屏 Compose UI 渲染（含语言下拉与翻译不完善提示用例），需要连接设备或模拟器运行：

```bash
# Windows
gradlew.bat :app:connectedDebugAndroidTest

# macOS / Linux
./gradlew :app:connectedDebugAndroidTest
```

| 覆盖范围 | 用例内容 |
|---|---|
| Room 迁移 | 1 → 2、2 → 3、3 → 4 迁移（读取 `app/schemas` 导出的 `1.json` ~ `4.json`）：既有会话与笔记不丢行、`index_notes_sessionId_sortOrder` 建成、补列与回填正确、通过 Room schema 校验 |
| 会话与笔记 DAO | `(sortOrder, 主键)` 排序语义、外键 `ON DELETE CASCADE`、`@Upsert` 与 `INSERT OR REPLACE` 冲突语义（含「更新会话不得级联删除未变化笔记」）、外键拒绝孤儿行、复合主键按行删除 |
| 其余 DAO | confirmed / material / goal / review card 的排序口径、REPLACE 覆盖语义、自增主键、外键约束与级联（删除目标级联删除计划；`confirmed_notes` / `plans` 插入前先准备父行） |
| 事务 | `withTransaction` 成功提交、块内异常整体回滚、外键失败连带回滚、返回值透传 |
| 接力配对码 | 格式校验、PBKDF2 + HMAC 签名 / 验签、有效期语义 |
| 接力包验签 | 未签名包拒绝、正确配对码通过 / 错误配对码失败、`authPayload` 覆盖字段被篡改后签名失效、签名随 JSON 线格式往返 |
| 端侧能力冒烟 | ML Kit 中文 OCR 与 PDFBox 文本提取在真实设备上的最小冒烟 |
| Compose UI 渲染 | 10 屏 `XxxContentTest` 共 17 个用例：假 UiState 喂无状态 `Content`，断言空态 / 关键区块与点击回调（Notes 确认入库、Relay 重新生成配对码、Capture 拍照识别、设置 / 采集语言下拉与译名副行 / 翻译不完善提示、Material / Profile 渲染等） |

CI 不执行仪器测试（未引入模拟器 Action），只通过 `:app:assembleDebugAndroidTest` 保证仪器测试可编译；运行需在本地或真机 / 模拟器执行 `connectedDebugAndroidTest`。Compose UI 测试使用 `androidx.compose.ui:ui-test-junit4`（含 `ui-test-manifest`），Espresso 固定 3.7.0（旧版 3.5.0 在 Android 17 上 `onIdle` 会因 `InputManager.getInstance` 被移除而崩溃）。

---

## 九、权限说明

| 权限 | 用途 | 时机 |
|---|---|---|
| `INTERNET`、`ACCESS_NETWORK_STATE` | 云端大模型、联网检索、能力探测 | 安装时声明 |
| `RECORD_AUDIO` | 实时语音转写、纯录音 | 首次使用时动态申请 |
| `POST_NOTIFICATIONS` | 复习提醒通知、语音采集前台服务常驻通知（Android 13+） | 发送复习提醒、启动语音采集时动态申请 |
| `RECEIVE_BOOT_COMPLETED` | 开机或应用更新后重新调度复习提醒 | 安装时声明 |
| `READ_CALENDAR`、`WRITE_CALENDAR` | 把每日计划写入系统日历 | 用户选择加入日历时动态申请 |
| `FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_MICROPHONE` | 语音采集前台服务（切后台/系统界面时保持采集） | 安装时声明，采集时启动 |
| `ACCESS_WIFI_STATE`、`CHANGE_WIFI_STATE`、`CHANGE_WIFI_MULTICAST_STATE` | Wi-Fi 直连与局域网服务发现 | 安装时声明 |
| `NEARBY_WIFI_DEVICES`（API 33+，`neverForLocation`） | 搜索附近 Wi-Fi 直连设备 / 局域网主机 | 使用相应接力通道时动态申请 |
| `ACCESS_FINE_LOCATION`、`ACCESS_COARSE_LOCATION`（仅 API 31–32） | Android 12/12L 的 Wi-Fi 直连与局域网发现 | 使用相应接力通道时动态申请 |
| `BLUETOOTH_CONNECT` | 蓝牙接力（连接已配对设备、RFCOMM 监听与传输；不扫描、不广播，故不申请 `BLUETOOTH_SCAN` / `BLUETOOTH_ADVERTISE`） | 使用蓝牙通道时动态申请 |
| `NFC` | NFC 碰一碰（HCE + ReaderMode）与 NDEF 标签读写 | 安装时声明 |

相机、麦克风、NFC、蓝牙、Wi-Fi、Wi-Fi Direct 均以 `required="false"` 声明为可选硬件特性；缺少对应硬件的设备可正常安装，相关功能会如实提示不可用。应用使用系统相机应用拍照，不申请 `CAMERA` 权限。

---

## 十、已知边界

- **系统版本**：最低 Android 12（API 31），目标 Android 17（API 37）；低于 Android 12 启动时会显示拒绝提示页，不进入应用。
- **无内置演示数据**：首次启动为空；所有内容来自用户采集或导入。`TestData.kt` 仅存在于 `app/src/test`，不会进入主程序。
- **云端能力取决于用户配置**：不内置任何密钥或代理；大模型地址与自定义检索端点必须为 `https://`；接口兼容性因服务商而异（`tools`、`response_format`、`/audio/transcriptions` 需服务商支持，不支持时按降级策略处理并如实标注）。
- **OCR / ASR / TTS 依赖设备能力**：ML Kit 中文模型随 APK 打包，离线可用；`SpeechRecognizer` 的端侧识别依赖系统语音服务与对应语言包，转写语言虽可选择设备支持语言，但实际能否识别取决于设备语音引擎与离线语言包，缺失或不可用时按 API 33+ 语言支持检查与既有回退链路如实提示；模拟器通常无真实麦克风输入。实时语音转写不自动切换云端。TTS 发音同样受设备已安装语音数据限制。
- **多语言翻译覆盖**：当前 168 个 locale 有完整译文（简体中文、英文基线，其余经机器翻译 + 校对）；其余小语种保留在语言列表中并回退英文，同时在语言下拉项与设置页提示「翻译不完善」。翻译未覆盖语句时界面会中英混排，属预期回退行为。
- **录音转写**：Android 没有系统级离线文件转写接口；录音笔记优先走云端 `/audio/transcriptions`，Android 13 及以上且系统支持端侧语音识别时可用系统音频文件转写兜底，Android 12 只能依赖云端；单文件上限 25 MB；转写后的文本会置为待确认供用户核对。
- **课下音视频**：支持读取元数据并进行云端内容转写，但视频暂不支持应用内播放、不随接力包迁移；长视频的切片与进度提示未实现；服务商不支持转写接口时只保留媒体信息并弹窗说明。
- **中文分词与实体抽取**：Android 无系统级中文 NLP；配置并开启对应云端功能时由云端模型抽取术语与实体；未配置或开关关闭时降级为规则切词（中文 bigram + 停用词），不声称具备语义级分词；入库术语标签可能缺失。
- **翻译**：翻译走云端，无端侧离线翻译；未配置云端或子开关关闭时不生成译文，不产生假译文。
- **疑点发现为 AI 推断**：`reason` 与建议可能不准确；采纳前须用户确认，采纳后只标记「待确认」并留痕，不自动改写正文；若笔记此前已入库，采纳会将其移出确认库与资料库镜像，需重新确认入库。
- **画像为统计而非测评**：VARK 由记录来源推断而非心理学测评；知识点热度未做同义词合并；掌握度只覆盖产生过复习反馈的卡片；样本少于 3 条时提示不稳定。
- **系统日历**：已写入事件按记录的 event id 做更新（时间 / 标题 / 说明变化时原地更新，重复点击不再重复创建）；用户在系统日历中删除过的事件会自动回落为新增；不支持删除已写入事件；需要系统存在可写日历并授予读写日历权限。
- **多通道接力依赖硬件与系统能力**：模拟器通常没有 NFC、蓝牙适配器，也可能不支持 Wi-Fi Direct，页面会如实显示不可用；Wi-Fi 直连需两台设备均支持 `FEATURE_WIFI_DIRECT`，Wi-Fi 局域网需同一局域网（或热点），蓝牙需已在系统设置中配对并授予附近设备权限，NFC 需两台支持 NFC 的设备或已写入的 NDEF 标签且 HCE 需解锁后读取；JSON 文件导出/导入不依赖无线硬件，可离线完成。
- **接力包边界**：100 KB 为包内提示阈值（超出时标记 `trimmed` 并提示超限），不阻断完整内容传输；分享文件、JSON 导出 / 导入、Wi-Fi 直连、局域网与蓝牙均发送完整包，但受单包 2M 字符 / 4 MB 帧硬上限约束，超过时直接生成仅会话索引包；NFC 另有 16 KB 载荷上限，超出降级为仅会话索引；媒体文件本体不随包迁移；接力包保存在本机 DataStore 且未加密，固定 7 天有效期；外部入口导入需用户确认；同一时间只能使用一个无线通道，离开接力页会取消任务；四条无线通道的传输载荷已加密（见 2.7），但本机 DataStore 中的接力包与 JSON 导出 / 分享文件仍为明文，且与 1.8.0 之前的版本不互通。
- **联网检索**：默认必应 RSS 依赖网络与必应服务可用性；自定义端点失败不回退必应；检索结果最多 4 条；关闭联网搜索后不发起任何检索请求。
- **本地存储**：业务数据保存在 Room 数据库 `flownote.db`（按行读写、差异写入、事务回滚），设置与画像快照等轻量键值仍在 Preferences DataStore；除云端密钥外，笔记正文、接力包等本地数据未加密；卸载或清除应用数据将丢失全部内容。
- **旧版本升级（1.8.0 起不再兼容旧数据）**：1.8.0 删除了所有旧版本数据兼容与迁移代码——不再读取或迁移此前版本保存在 SharedPreferences（`flownote_store`）与 Preferences DataStore 整块 JSON（`sessions_json`、`flownote_confirmed_db_json`、`flownote_materials_json`、`flownote_material_cats_json`、`flownote_goals_json`、`flownote_plans_json`、`review_cards_v1`、`review_deleted_cards_v1`）中的业务数据，也不再把旧版配置 JSON 中的明文 API Key 迁入安全存储或清理旧版 Keystore 数据；从 1.7 及更早版本覆盖安装后，本地笔记 / 资料 / 目标 / 复习进度与云端配置均视为不存在，需在旧版本中通过接力 JSON 导出备份并重新填写云端配置。
- **资源与混淆**：默认 `values/` 为英文回退，各语言 `strings.xml` 与基准键集合 / 占位符一致、代码引用键齐全（lint 将 `MissingTranslation` / `UnusedResources` 视为错误）；未翻译 key 自动回退英文。发布包开启 R8，项目与 Tink / PDFBox / ML Kit / Room / kotlinx.serialization 的保留规则见 `app/proguard-rules.pro`。
- **语言切换**：默认跟随设备语言；可在应用内下拉菜单或 Android 13+ 系统「应用语言」设置中更改，两者双向同步。切换原地生效（不重建 Activity），界面文案、布局方向（RTL）、桌面小组件、通知、朗读 TTS、云端回复语言与规则词表随之更新；仅影响语言展示与输出语言，不改变功能逻辑、用户笔记正文或存储结构。切换前已经显示在界面上的临时状态文案（如进行中的识别/导入进度、上一次测试连接结果、日历同步结果提示）在下次更新前会保留旧语言。API 31-32 无系统应用语言入口，仅支持应用内选择与跟随系统语言。
- **界面自适应**：应用以 Compose 响应式布局与系统 insets 适配不同屏幕尺寸与折叠/横竖屏变化，但不区分设备类型，也不提供设备类型手动校正或按设备类型切换布局。
