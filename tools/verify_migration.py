#!/usr/bin/env python3
"""离线校验 Room 迁移链 2→3→4：直接从 Kotlin 源码提取 MIGRATION_2_3 / MIGRATION_3_4，
在真实 sqlite3 上从 schema 2 建库、顺序执行迁移，再与 schema 4.json 比对结构。

为什么放在仓库里：迁移是本项目最容易出错的一段（DROP TABLE + ALTER RENAME + 孤儿过滤 + 外键），
而仪器测试在没有模拟器的环境（含 CI 的编译任务）里不会执行。这个脚本不依赖 Android 设备，
可以直接进 CI，并且 SQL 从 FlowNoteDatabase.kt 提取，不会和源码漂移。

用法：python3 tools/verify_migration.py
"""
import json
import re
import sqlite3
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SCHEMA_DIR = ROOT / "app/schemas/com.flownote.learning.data.FlowNoteDatabase"
DB_SOURCE = ROOT / "app/src/main/kotlin/com/flownote/learning/data/FlowNoteDatabase.kt"

S2 = json.loads((SCHEMA_DIR / "2.json").read_text(encoding="utf-8"))["database"]
S4 = json.loads((SCHEMA_DIR / "4.json").read_text(encoding="utf-8"))["database"]

failures = []


def fail(msg):
    failures.append(msg)


def kotlin_string_arg(block, start):
    """返回 db.execSQL(...) 括号内的 Kotlin 源码片段（按括号配对、跳过字符串内的括号）。"""
    i = block.index("(", start)
    depth, j, in_str, escaped = 0, i, False, False
    while j < len(block):
        ch = block[j]
        if in_str:
            if escaped:
                escaped = False
            elif ch == "\\":
                escaped = True
            elif ch == '"':
                in_str = False
        elif ch == '"':
            in_str = True
        elif ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
            if depth == 0:
                return block[i + 1:j]
        j += 1
    raise ValueError("execSQL 括号未闭合")


def extract_migration_sql(start_marker, end_marker):
    """从指定 Migration 块提取按序执行的 SQL，拼接跨行字符串字面量。"""
    src = DB_SOURCE.read_text(encoding="utf-8")
    start = src.index(start_marker)
    end = src.index(end_marker, start)
    block = src[start:end]
    stmts = []
    pos = 0
    while True:
        call = block.find("db.execSQL", pos)
        if call < 0:
            break
        args = kotlin_string_arg(block, call)
        literals = re.findall(r'"((?:[^"\\]|\\.)*)"', args)
        if not literals:
            raise ValueError("execSQL 中没有字符串字面量")
        sql = "".join(lit.replace('\\"', '"').replace("\\\\", "\\") for lit in literals)
        stmts.append(sql)
        pos = call + len("db.execSQL")
    return stmts


def create_v2(conn):
    for e in S2["entities"]:
        conn.execute(e["createSql"].replace("${TABLE_NAME}", e["tableName"]))
        for idx in e.get("indices") or []:
            conn.execute(idx["createSql"].replace("${TABLE_NAME}", e["tableName"]))


def seed(conn):
    conn.execute("INSERT INTO sessions VALUES ('s1','会话','课程',1700000000000,'dev','in',0)")
    conn.execute("INSERT INTO sessions VALUES ('s2','会话2','课程',1700000000000,'dev','in',1)")
    conn.execute("INSERT INTO notes VALUES ('s1','n1',0,'正文','正文','ocr','板书',0,0.9,'confirmed','','','','',0,0,0)")
    # 跨会话重复 id：回填子查询不能任取一行，只能放弃该行外键（sessionId = NULL）
    conn.execute("INSERT INTO notes VALUES ('s1','dup',1,'重复','重复','ocr','',0,0.9,'confirmed','','','','',0,0,0)")
    conn.execute("INSERT INTO notes VALUES ('s2','dup',0,'重复2','重复2','ocr','',0,0.9,'confirmed','','','','',0,0,0)")
    conn.execute("INSERT INTO confirmed_notes VALUES ('n1','s1','课程','in','ocr','',0.9,0,0,1,2,'摘录',0)")
    conn.execute("INSERT INTO confirmed_notes VALUES ('orphan','s9','课程','in','ocr','',0.9,0,0,1,2,'孤儿',1)")
    conn.execute("INSERT INTO goals VALUES ('g1','目标','课程','in','week',30,'',1,0,0)")
    conn.execute("INSERT INTO plans VALUES ('p1','g1','目标','内容',5,'llm',0,'','[]',0,'[]',0)")
    conn.execute("INSERT INTO plans VALUES ('p2','g-missing','目标','内容',5,'llm',0,'','[]',0,'[]',1)")
    # materials（v2 无 sessionId）：合法镜像 / 孤儿镜像 / 手工资料
    conn.execute(
        "INSERT INTO materials VALUES ('n1','镜像','正文','课程','in','zh','ocr','','','',1,'n1','','',0)"
    )
    conn.execute(
        "INSERT INTO materials VALUES ('orphan-mat','孤儿','正文','课程','in','zh','ocr','','','',1,'missing','','',1)"
    )
    conn.execute(
        "INSERT INTO materials VALUES ('mat-1','手工','正文','课程','in','zh','paste','','','',1,'','','',2)"
    )
    conn.execute(
        "INSERT INTO materials VALUES ('dup','跨会话重复','正文','课程','in','zh','ocr','','','',1,'dup','','',3)"
    )
    # review_cards（v2 无 sessionId）：合法卡片 / 孤儿卡片 / 空来源卡片
    conn.execute(
        "INSERT INTO review_cards VALUES ('card-n1','q','a','n1','','review','','',0,0,'',1,2,0)"
    )
    conn.execute(
        "INSERT INTO review_cards VALUES ('card-orphan','q','a','missing','','review','','',0,0,'',1,2,1)"
    )
    conn.execute(
        "INSERT INTO review_cards VALUES ('card-empty','q','a','','','review','','',0,0,'',1,2,2)"
    )
    conn.execute(
        "INSERT INTO review_cards VALUES ('card-dup','q','a','dup','','review','','',0,0,'',1,2,3)"
    )
    conn.commit()


def expected_columns(entity):
    """从 createSql 解析列名/类型/notnull/pk 序号。"""
    sql = entity["createSql"]
    body = sql[sql.index("(") + 1: sql.rindex(")")]
    parts, depth, buf = [], 0, ""
    for ch in body:
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
        if ch == "," and depth == 0:
            parts.append(buf.strip())
            buf = ""
        else:
            buf += ch
    parts.append(buf.strip())

    cols = {}
    pk_cols = (entity.get("primaryKey") or {}).get("columnNames") or []
    for part in parts:
        if part.startswith("PRIMARY KEY") or part.startswith("FOREIGN KEY"):
            continue
        m = re.match(r"`([^`]+)`\s+([A-Z].*)$", part)
        if not m:
            fail(f"无法解析列定义 {entity['tableName']}: {part}")
            continue
        name = m.group(1)
        typ = m.group(2).split()[0]
        notnull = ("NOT NULL" in part) or ("AUTOINCREMENT" in part)
        pk_pos = pk_cols.index(name) + 1 if name in pk_cols else 0
        cols[name] = (typ, notnull, pk_pos)
    return cols


def scalar(conn, sql):
    return conn.execute(sql).fetchone()[0]


def check(conn):
    conn.execute("PRAGMA foreign_keys = ON")
    for e in S4["entities"]:
        table = e["tableName"]
        exp_cols = expected_columns(e)
        got_cols = {r[1]: (r[2], bool(r[3]), r[5]) for r in conn.execute(f"PRAGMA table_info(`{table}`)")}
        if got_cols != exp_cols:
            fail(f"{table} 列结构不一致\n  期望 {exp_cols}\n  实际 {got_cols}")

        exp_fks = {
            (f["table"], tuple(f["columns"]), tuple(f["referencedColumns"]), f["onDelete"].upper())
            for f in (e.get("foreignKeys") or [])
        }
        grouped = {}
        for r in conn.execute(f"PRAGMA foreign_key_list(`{table}`)"):
            grouped.setdefault((r[0], r[2], r[6]), []).append((r[1], r[3], r[4]))
        got_fks = {
            (tgt,
             tuple(c[1] for c in sorted(cols)),
             tuple(c[2] for c in sorted(cols)),
             (action or "NO ACTION").upper())
            for (_, tgt, action), cols in grouped.items()
        }
        if got_fks != exp_fks:
            fail(f"{table} 外键不一致\n  期望 {exp_fks}\n  实际 {got_fks}")

        exp_idx = {(idx["name"], tuple(idx["columnNames"])) for idx in (e.get("indices") or [])}
        got_idx = set()
        for r in conn.execute(f"PRAGMA index_list(`{table}`)"):
            name = r[1]
            if name.startswith("sqlite_autoindex"):
                continue
            cols = [c[2] for c in conn.execute(f"PRAGMA index_info(`{name}`)")]
            got_idx.add((name, tuple(cols)))
        if got_idx != exp_idx:
            fail(f"{table} 索引不一致\n  期望 {exp_idx}\n  实际 {got_idx}")

    # 2→3：合法确认/计划保留，孤儿过滤
    confirmed = [r[0] for r in conn.execute("SELECT noteId FROM confirmed_notes ORDER BY noteId")]
    if confirmed != ["n1"]:
        fail(f"confirmed_notes 迁移后数据不对（应只保留合法行）: {confirmed}")
    plans = [r[0] for r in conn.execute("SELECT id FROM plans ORDER BY id")]
    if plans != ["p1"]:
        fail(f"plans 迁移后数据不对（应只保留合法行）: {plans}")

    # 3→4：镜像/卡片回填 sessionId，孤儿过滤，手工数据保留 NULL
    if scalar(conn, "SELECT COUNT(*) FROM materials") != 3:
        fail(f"materials 数量不对（应保留镜像 + 手工 + 重复 id 行）: {scalar(conn, 'SELECT COUNT(*) FROM materials')}")
    if scalar(conn, "SELECT COUNT(*) FROM materials WHERE id='dup'") != 1:
        fail("重复 note id 的镜像资料被误删")
    if scalar(conn, "SELECT sessionId FROM materials WHERE id='dup'") is not None:
        fail("重复 note id 的镜像资料不应猜 sessionId，应为 NULL")
    if scalar(conn, "SELECT COUNT(*) FROM materials WHERE id='orphan-mat'") != 0:
        fail("孤儿镜像未被过滤")
    if scalar(conn, "SELECT sessionId FROM materials WHERE id='n1'") != "s1":
        fail("镜像 materials.sessionId 未回填")
    if scalar(conn, "SELECT sessionId FROM materials WHERE id='mat-1'") is not None:
        fail("手工资料 sessionId 应为 NULL")
    if scalar(conn, "SELECT COUNT(*) FROM review_cards") != 3:
        fail(f"review_cards 数量不对（应保留合法 + 空来源 + 重复 id 行）: {scalar(conn, 'SELECT COUNT(*) FROM review_cards')}")
    if scalar(conn, "SELECT COUNT(*) FROM review_cards WHERE id='card-dup'") != 1:
        fail("重复 note id 的卡片被误删")
    if scalar(conn, "SELECT sessionId FROM review_cards WHERE id='card-dup'") is not None:
        fail("重复 note id 的卡片不应猜 sessionId，应为 NULL")
    if scalar(conn, "SELECT COUNT(*) FROM review_cards WHERE id='card-orphan'") != 0:
        fail("孤儿卡片未被过滤")
    if scalar(conn, "SELECT sessionId FROM review_cards WHERE id='card-n1'") != "s1":
        fail("review_cards.sessionId 未回填")
    if scalar(conn, "SELECT sessionId FROM review_cards WHERE id='card-empty'") is not None:
        fail("空来源卡片 sessionId 应为 NULL")

    # 外键真生效：删 note 级联删 confirmed / 镜像资料 / 卡片；删 goal 级联删 plan
    conn.execute("DELETE FROM notes WHERE sessionId='s1' AND id='n1'")
    if scalar(conn, "SELECT COUNT(*) FROM confirmed_notes") != 0:
        fail("confirmed_notes 未随 notes 级联删除")
    if scalar(conn, "SELECT COUNT(*) FROM materials WHERE id='n1'") != 0:
        fail("镜像资料未随 notes 级联删除")
    if scalar(conn, "SELECT COUNT(*) FROM review_cards WHERE id='card-n1'") != 0:
        fail("卡片未随 notes 级联删除")
    if scalar(conn, "SELECT COUNT(*) FROM materials WHERE id='mat-1'") != 1:
        fail("手工资料被误删")
    if scalar(conn, "SELECT COUNT(*) FROM materials WHERE id='dup'") != 1:
        fail("重复 id 镜像资料被误删（应保留但无外键）")
    if scalar(conn, "SELECT COUNT(*) FROM review_cards WHERE id='card-empty'") != 1:
        fail("空来源卡片被误删")
    if scalar(conn, "SELECT COUNT(*) FROM review_cards WHERE id='card-dup'") != 1:
        fail("重复 id 卡片被误删（应保留但无外键）")
    conn.execute("DELETE FROM goals WHERE id='g1'")
    if scalar(conn, "SELECT COUNT(*) FROM plans") != 0:
        fail("plans 未随 goals 级联删除")


def main():
    try:
        stmts_23 = extract_migration_sql("val MIGRATION_2_3", "val MIGRATION_3_4")
        stmts_34 = extract_migration_sql("val MIGRATION_3_4", "val MIGRATIONS")
    except Exception as e:
        print(f"MIGRATION VERIFY: FAIL\n- 无法从 FlowNoteDatabase.kt 提取迁移 SQL: {e}")
        return 1
    if len(stmts_23) < 8 or len(stmts_34) < 6:
        print(f"MIGRATION VERIFY: FAIL\n- 提取到的语句数异常: 2→3={len(stmts_23)} 3→4={len(stmts_34)}")
        return 1

    conn = sqlite3.connect(":memory:")
    conn.execute("PRAGMA foreign_keys = ON")
    create_v2(conn)
    seed(conn)
    for stmt in stmts_23 + stmts_34:
        conn.execute(stmt)
    conn.commit()
    check(conn)

    if failures:
        print("MIGRATION VERIFY: FAIL")
        for f in failures:
            print("-", f)
        return 1
    print(f"MIGRATION VERIFY: PASS（2→3 {len(stmts_23)} 条，3→4 {len(stmts_34)} 条）")
    print(f"表数量 v2={len(S2['entities'])} v4={len(S4['entities'])}")
    return 0


if __name__ == "__main__":
    sys.exit(main())