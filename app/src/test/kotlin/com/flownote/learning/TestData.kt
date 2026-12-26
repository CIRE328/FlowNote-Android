package com.flownote.learning

import com.flownote.learning.model.NoteItem
import com.flownote.learning.model.NoteSource
import com.flownote.learning.model.StudyScene
import com.flownote.learning.model.StudySession
import java.util.Calendar

object TestData {
    private fun todayAt(hour: Int, minute: Int): Long {
        val now = System.currentTimeMillis()
        val cal = Calendar.getInstance()
        cal.timeInMillis = now
        val passed = cal.get(Calendar.HOUR_OF_DAY) * 3600000L + cal.get(Calendar.MINUTE) * 60000L +
            cal.get(Calendar.SECOND) * 1000L + cal.get(Calendar.MILLISECOND)
        return now - passed + hour * 3600000L + minute * 60000L
    }

    private fun make(
        id: String, text: String, source: NoteSource, ref: String,
        timestamp: Long, confidence: Double, tags: String
    ): NoteItem = NoteItem(
        id = id,
        text = text,
        source = source,
        sourceRef = ref,
        timestamp = timestamp,
        confidence = confidence,
        tags = tags
    )

    fun createDemoSessions(): List<StudySession> {
        val list = ArrayList<StudySession>()

        list.add(
            StudySession(
                id = "test-session-A",
                title = "【测试数据集】A 数据结构·二叉树（课堂）",
                course = "数据结构",
                createdAt = todayAt(9, 0),
                device = "手机",
                scene = StudyScene.IN_CLASS,
                notes = listOf(
                    make("A1", "二叉树的遍历分为前序、中序、后序三种，前序遍历先访问根节点再递归左右子树。", NoteSource.AUDIO, "录音 00:12", 12000, 0.95, "二叉树;前序遍历;递归"),
                    make("A2", "中序遍历：左子树 → 根节点 → 右子树；对二叉搜索树可得到有序序列。", NoteSource.OCR, "板书 #2", 45000, 0.91, "二叉树;中序遍历;二叉搜索树"),
                    make("A3", "层序遍历用队列实现，好像是每次把左右孩子一起入队……", NoteSource.OCR, "板书 #3", 98000, 0.68, "二叉树;层序遍历;队列"),
                    make("A4", "注意：递归遍历要写好终止条件，否则栈会溢出。", NoteSource.HANDWRITING, "手写批注 1", 156000, 0.93, "二叉树;递归;栈"),
                    make("A5", "二叉树是每个节点最多有两个子节点的树结构，根节点没有父节点。", NoteSource.OCR, "板书 #4", 210000, 0.97, "二叉树;根节点")
                )
            )
        )

        val b4 = make("B4", "斐波那契数列用滚动数组可以把空间压到 O(n)。", NoteSource.AUDIO, "录音 03:10", 190000, 0.96, "动态规划;滚动数组")
            .applyCorrection("斐波那契数列用滚动数组可以把空间压到 O(1)，不是 O(n)。")
            .copy(confidence = 1.0)
        list.add(
            StudySession(
                id = "test-session-B",
                title = "【测试数据集】B 数据结构·动态规划（课下）",
                course = "数据结构",
                createdAt = todayAt(20, 0),
                device = "手机",
                scene = StudyScene.AFTER_CLASS,
                notes = listOf(
                    make("B1", "动态规划的核心是状态定义与状态转移方程，重叠子问题用备忘录避免重复计算。", NoteSource.AUDIO, "录音 00:20", 20000, 0.94, "动态规划;状态转移;备忘录"),
                    make("B2", "背包问题好像是二维 dp，大概要倒序遍历容量……不太确定。", NoteSource.HANDWRITING, "手写批注 2", 76000, 0.62, "动态规划;背包问题"),
                    make("B3", "最长公共子序列的状态 dp[i][j] 表示前 i 个与前 j 个字符的 LCS 长度。", NoteSource.OCR, "板书 #1", 132000, 0.90, "动态规划;最长公共子序列"),
                    b4
                )
            )
        )

        list.add(
            StudySession(
                id = "test-session-C",
                title = "【测试数据集】C 机器学习·梯度下降（课堂）",
                course = "机器学习导论",
                createdAt = todayAt(14, 0),
                device = "手机",
                scene = StudyScene.IN_CLASS,
                notes = listOf(
                    make("C1", "梯度下降沿损失函数负梯度方向更新参数，学习率太大容易震荡，太小收敛慢。", NoteSource.AUDIO, "录音 00:35", 35000, 0.95, "梯度下降;损失函数;学习率"),
                    make("C2", "批量梯度下降用全部样本，小批量梯度下降每次取一个 batch，是工程里的常用折中。", NoteSource.OCR, "板书 #2", 88000, 0.89, "梯度下降;小批量梯度下降"),
                    make("C3", "学习率好像越大收敛越快，可能也不一定，这个我不太确定。", NoteSource.HANDWRITING, "手写批注 3", 145000, 0.58, "梯度下降;学习率")
                )
            )
        )

        list.add(
            StudySession(
                id = "test-session-D",
                title = "【测试数据集】D 机器学习·论文研读（课下）",
                course = "机器学习导论",
                createdAt = todayAt(20, 40),
                device = "手机",
                scene = StudyScene.AFTER_CLASS,
                notes = listOf(
                    make("D1", "Attention Is All You Need 里用多头注意力替代循环结构，位置编码用来保留序列顺序信息。", NoteSource.OCR, "板书 #1", 30000, 0.90, "注意力机制;位置编码"),
                    make("D2", "术语对照：overfitting 过拟合、regularization 正则化、gradient descent 梯度下降。", NoteSource.HANDWRITING, "手写批注 1", 96000, 0.93, "过拟合;正则化;梯度下降")
                )
            )
        )
        return list
    }

    fun createEmptySession(): StudySession =
        StudySession("session-" + System.currentTimeMillis(), "未命名课堂记录", "未分类", System.currentTimeMillis(), "手机")

    fun createOversizedSession(): StudySession {
        val chunk = "超限测试内容：用于验证接力包超过 100KB 时剔除完整笔记并给出明确提示。"
        val notes = (0 until 320).map { i ->
            NoteItem(
                id = "over-$i",
                text = chunk + " #" + i.toString(),
                source = NoteSource.OCR,
                sourceRef = "板书 #" + i.toString(),
                timestamp = i * 1000L,
                confidence = 0.9,
                tags = "超限;测试"
            )
        }
        return StudySession(
            id = "test-session-over",
            title = "【测试数据集】超限会话",
            course = "数据结构",
            createdAt = todayAt(10, 0),
            device = "手机",
            notes = notes
        )
    }
}
