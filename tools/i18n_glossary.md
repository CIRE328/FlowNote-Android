# FlowNote 翻译术语表

机翻与校对统一使用以下固定译法（除产品名 FlowNote 外，按目标语言给出对应译名后再导入）：

| 源文（zh-CN） | 英文基线（en-US） | 说明 |
| --- | --- | --- |
| FlowNote | FlowNote | 产品名不翻译 |
| 接力 | Relay | 产品核心概念，统一译作 Relay，不译为 handoff/relay race |
| 采集 | Capture | 入口与动作统一 Capture，不用 Collect/Record |
| 资料库 | Library | `Library`，不用 Material Library |
| 复习卡 | Review Card | 也不译为 Flashcard |
| 画像 | Profile | 学习者画像统一 Learner Profile |
| 学习会话 | Study Session | 会话统一 Session，不译为 Conversation |
| 存疑点 | Doubt | 疑点统一 Doubt |
| 已入库 | Confirmed | 笔记状态 Confirmed / Corrected / Unchecked |
| 朗读 | Read Aloud | TTS 朗读入口统一 Read Aloud |
| 实时语音转写 | Live Transcription | 不用 Real-time Speech-to-Text |

规则：

1. 占位符（`%1$s`、`%2$s` 等）顺序与数量必须与中文/英文基准一致；禁止在译文中拆散或删除。
2. 不要把 `\n`、`\u0020` 等转义改成普通字符；文案两端引号与 XML 特殊字符需保持合法。
3. 机器翻译产出放入 `translations/<locale>.json`，经 `tools/i18n_import.py` 导入后再跑 `tools/i18n_coverage.py`；未补齐前该语言在语言下拉中标注「翻译不完善」并回退英文。
4. 关键词/启发式词表（`LanguageLexicon.kt`）新增语言时，需同步补充该语言的疑问/不确定/转折/过程/定义/停用词，保证离线规则效果与中英对等。
