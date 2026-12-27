#!/usr/bin/env python3
"""iPhoneのスクリーンタイムをMacのknowledgeC.dbから取り込む。

前提: iPhoneとMacで同じApple ID、スクリーンタイム「デバイス間で共有」オン。
実行するプロセスにフルディスクアクセスが必要。
取り込んだ区間は通常のキューへ積み、既存のflushでカレンダーへ送る。
"""
import hashlib
import json
import os
import shutil
import sqlite3
import sys
import tempfile
import time
from datetime import datetime, timezone

CONFIG_DIR = os.path.expanduser("~/.config/app-usage-logger")
DATA_DIR = os.path.expanduser("~/.local/share/app-usage-logger")
QUEUE_PATH = os.path.join(DATA_DIR, "queue.jsonl")
STATE_PATH = os.path.join(DATA_DIR, "ios-import-state.json")
KNOWLEDGE_DB = os.path.expanduser(
    "~/Library/Application Support/Knowledge/knowledgeC.db")
COCOA_EPOCH = 978307200


def load_state():
    try:
        with open(STATE_PATH) as f:
            return json.load(f)
    except (OSError, ValueError):
        return {"last_end": 0}


def save_state(state):
    os.makedirs(DATA_DIR, exist_ok=True)
    with open(STATE_PATH, "w") as f:
        json.dump(state, f)


def segment_id(device, app, start, end):
    raw = f"{device}|{app}|{start}|{end}".encode()
    return hashlib.sha256(raw).hexdigest()[:32]


def main():
    if not os.path.exists(KNOWLEDGE_DB):
        print("knowledgeC.dbが見つかりません: " + KNOWLEDGE_DB)
        return 1
    # ライブDBを直接触らずコピーして読む
    tmp = tempfile.mkdtemp()
    copied = os.path.join(tmp, "knowledgeC.db")
    try:
        shutil.copy2(KNOWLEDGE_DB, copied)
        for suffix in ("-wal", "-shm"):
            if os.path.exists(KNOWLEDGE_DB + suffix):
                shutil.copy2(KNOWLEDGE_DB + suffix, copied + suffix)
    except PermissionError:
        print("読み取り権限がありません。フルディスクアクセスを許可してください。")
        return 1
    state = load_state()
    since = state.get("last_end", 0)
    rows = []
    try:
        con = sqlite3.connect("file:" + copied + "?mode=ro", uri=True)
        cur = con.execute(
            """
            SELECT o.ZVALUESTRING, o.ZSTARTDATE, o.ZENDDATE,
                   s.ZDEVICEID, s.ZDEVICEMODEL
            FROM ZOBJECT o
            LEFT JOIN ZSOURCE s ON o.ZSOURCE = s.Z_PK
            WHERE o.ZSTREAMNAME IN ('/app/usage', '/app/inFocus')
              AND o.ZENDDATE > ?
              AND s.ZDEVICEID IS NOT NULL
            ORDER BY o.ZSTARTDATE
            """,
            (since - COCOA_EPOCH,),
        )
        rows = cur.fetchall()
        con.close()
    except sqlite3.Error as e:
        print("DB読み取りエラー: " + str(e))
        return 1
    finally:
        shutil.rmtree(tmp, ignore_errors=True)
    if not rows:
        print("新しいiOS区間はありません")
        return 0
    os.makedirs(DATA_DIR, exist_ok=True)
    max_end = since
    count = 0
    with open(QUEUE_PATH, "a") as queue:
        for app, start_cocoa, end_cocoa, device_id, model in rows:
            if not app or end_cocoa <= start_cocoa:
                continue
            start = start_cocoa + COCOA_EPOCH
            end = end_cocoa + COCOA_EPOCH
            max_end = max(max_end, end)
            device = "iphone"
            sid = segment_id(device, app, int(start), int(end))
            desc = "\n".join([
                "device=" + device,
                "app=" + app,
                "app_id=" + app,
                "source=ios-knowledgec",
                "segment_id=" + sid,
            ])
            event = {
                "summary": app,
                "description": desc,
                "start": {"dateTime": datetime.fromtimestamp(
                    start, timezone.utc).isoformat()},
                "end": {"dateTime": datetime.fromtimestamp(
                    end, timezone.utc).isoformat()},
                "extendedProperties": {"private": {
                    "device": device, "app_id": app,
                    "source": "ios-knowledgec", "segment_id": sid}},
            }
            queue.write(json.dumps(event) + "\n")
            count += 1
    state["last_end"] = max_end
    save_state(state)
    print(f"iOS区間 {count} 件をキューへ追加しました")
    return 0


if __name__ == "__main__":
    sys.exit(main())
