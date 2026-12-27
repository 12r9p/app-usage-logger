#!/usr/bin/env python3
"""Read-only reader for the "25 Screen Time" calendar.

Muse (or any agent) should consume this formatted output instead of raw
calendar events. Raw segments are noisy: system UI (Watch face, SpringBoard,
auth prompts), multi-device overlaps, and tiny fragments. This tool only
reads; it never writes to the calendar.

Improve it incrementally: when a question needs data this output lacks,
add a field/option here rather than re-deriving it ad hoc each time.

Examples:
  screen_time_reader.py --date 2026-12-27
  screen_time_reader.py --date 2026-12-27 --format md
  screen_time_reader.py --from 2026-12-25 --to 2026-12-27 --min-minutes 5
  screen_time_reader.py --date 2026-12-27 --raw-file events.json   # offline/test

Privacy: window titles and URLs are omitted unless --include-titles is set.
"""
import argparse
import collections
import datetime as dt
import json
import os
import re
import subprocess
import sys
from pathlib import Path
from zoneinfo import ZoneInfo

SCHEMA = "screen-time-reader/v1"
TZ = ZoneInfo("Asia/Tokyo")
CLI = "/opt/hatch/bin/hatch_gws_cli"
CALENDAR_ID_FILES = [
    Path.home() / "workspace/life/calendar-ids-2026-12-21.json",
]

# System noise: present in raw data, not "what the user was doing".
SYSTEM_RE = re.compile(
    r"carousel|springboard|control-center|ScreenshotServices|LocalAuthentication"
    r"|PosterBoard|SharingViewService|AuthenticationServicesUI|ServicesPaymentAngel"
    r"|loginwindow|lockscreen|screen.?lock|systemui|システム UI|launcher",
    re.I,
)

# Display names / categories mirrored from the Now Dashboard usage page
# (now-dashboard/src/worker.js). Keep roughly in sync; exact parity is not
# required for clue-level reading.
APP_NAMES = {
    "com.apple.MobileSMS": "メッセージ", "com.apple.mobilecal": "カレンダー",
    "com.apple.Preferences": "設定", "com.google.ios.youtube": "YouTube",
    "com.apple.mobiletimer": "時計", "com.facebook.hatch": "Muse",
    "com.apple.DocumentsApp": "ファイル", "com.apple.Preview": "プレビュー",
    "com.goodnotesapp.x": "GoodNotes", "com.apple.mobilemail": "メール",
    "com.apple.weather": "天気", "com.apple.shortcuts": "ショートカット",
    "com.apple.AppStore": "App Store", "com.apple.reminders": "リマインダー",
    "com.apple.mobilenotes": "メモ", "com.apple.findmy": "探す",
    "com.apple.mobileslideshow": "写真", "org.whispersystems.signal": "Signal",
    "com.automattic.beeper": "Beeper", "com.google.gemini": "Gemini",
    "com.hammerandchisel.discord": "Discord", "com.google.Drive": "Google Drive",
    "com.apple.mobilesafari": "Safari", "com.google.Dynamite": "Google Chat",
    "com.apple.Health": "ヘルスケア", "md.obsidian": "Obsidian",
    "com.spotify.client": "Spotify", "jp.naver.line": "LINE",
    "com.newchat.hai": "setlog", "com.atebits.Tweetie2": "X",
    "com.burbn.instagram": "Instagram", "com.apple.camera": "カメラ",
    "com.google.calendar": "Googleカレンダー", "ghostty": "Ghostty",
}

CATEGORY_RULES = [
    ("SNS", {"x.com", "instagram.com", "threads.net", "note.com"},
     {"X", "Instagram", "Threads", "com.atebits.Tweetie2", "com.burbn.instagram", "com.newchat.hai"}),
    ("動画", {"youtube.com", "nicovideo.jp", "twitch.tv"},
     {"com.google.ios.youtube", "com.amazon.aiv.AIVApp", "com.netflix.Netflix"}),
    ("AI", {"gemini.google.com", "chatgpt.com", "claude.ai"},
     {"Muse", "ChatGPT", "Claude", "com.google.gemini", "com.facebook.hatch"}),
    ("仕事・開発", {"github.com", "console.cloud.google.com", "calendar.google.com", "accounts.google.com"},
     {"Ghostty", "ghostty", "Visual Studio Code", "Code", "Xcode", "Terminal", "Calendar",
      "com.goodnotesapp.x", "com.apple.Preview", "md.obsidian", "com.apple.DocumentsApp",
      "com.apple.mobilenotes", "com.apple.mobilecal", "com.apple.reminders", "com.google.Drive"}),
    ("コミュニケーション", set(),
     {"Discord", "Slack", "LINE", "Messages", "Mail", "Beeper", "メッセージ",
      "com.apple.MobileSMS", "com.apple.mobilemail", "com.hammerandchisel.discord",
      "jp.naver.line", "org.whispersystems.signal", "net.whatsapp.WhatsApp",
      "com.automattic.beeper", "com.google.Dynamite"}),
]


def display_name(key):
    if key in APP_NAMES:
        return APP_NAMES[key]
    if re.fullmatch(r"[a-z]{2,}\.[a-z0-9.-]+\.[a-z0-9-]+", key or "", re.I) \
            and not re.search(r"\.(com|dev|io|jp|net|org)$", key):
        return key.split(".")[-1]
    return key


def category_of(app, domain):
    for name, domains, apps in CATEGORY_RULES:
        if domain in domains or app in apps or (name == "仕事・開発" and domain.startswith("docs.")):
            return name
    return "その他"


def parse_description(text):
    out = {}
    for line in (text or "").splitlines():
        if "=" in line:
            k, v = line.split("=", 1)
            out[k.strip()] = v.strip()
    return out


def parse_dt(value):
    if not value:
        return None
    return dt.datetime.fromisoformat(value.replace("Z", "+00:00"))


def calendar_id(explicit=None):
    if explicit:
        return explicit
    if os.environ.get("SCREEN_TIME_CALENDAR_ID"):
        return os.environ["SCREEN_TIME_CALENDAR_ID"]
    for path in CALENDAR_ID_FILES:
        if path.exists():
            data = json.loads(path.read_text())
            if data.get("25"):
                return data["25"]
    raise SystemExit("25 Screen Time のカレンダーIDが見つかりません。--calendar-id か環境変数で指定してください。")


def fetch_events(cal_id, start, end):
    """Read-only paginated fetch. Stops (no retry) on rate limit."""
    items, page_token = [], None
    while True:
        params = {
            "calendarId": cal_id,
            "timeMin": start.isoformat(),
            "timeMax": end.isoformat(),
            "singleEvents": True,
            "orderBy": "startTime",
            "maxResults": 250,
        }
        if page_token:
            params["pageToken"] = page_token
        proc = subprocess.run(
            [CLI, "calendar", "events", "list", "--params", json.dumps(params), "--format", "json"],
            capture_output=True, text=True, timeout=120,
        )
        if proc.returncode != 0:
            raise SystemExit(f"カレンダー取得に失敗しました（再試行しません）: {proc.stderr.strip()[:500]}")
        data = json.loads(proc.stdout)
        if isinstance(data, dict) and data.get("kind") == "connector_rate_limited":
            raise SystemExit("カレンダー上限に達しています。時間を置いて再実行してください。")
        items.extend(data.get("items") or [])
        page_token = data.get("nextPageToken")
        if not page_token:
            return items


def normalize(items, start, end, include_system=False, include_titles=False):
    segments, excluded = [], {"count": 0, "minutes": 0.0}
    for it in items:
        s = parse_dt((it.get("start") or {}).get("dateTime"))
        e = parse_dt((it.get("end") or {}).get("dateTime"))
        if not s or not e:
            continue
        s, e = max(s, start), min(e, end)  # clip to requested range
        if e <= s:
            continue
        meta = parse_description(it.get("description"))
        app = meta.get("app") or it.get("summary") or ""
        app_id = meta.get("app_id") or app
        minutes = (e - s).total_seconds() / 60
        if not include_system and SYSTEM_RE.search(app_id or app):
            excluded["count"] += 1
            excluded["minutes"] += minutes
            continue
        seg = {
            "start": s, "end": e, "minutes": minutes,
            "device": meta.get("device") or "不明",
            "app": app, "app_id": app_id,
            "name": display_name(app_id if app_id in APP_NAMES else app),
            "domain": meta.get("domain") or "",
            "source": meta.get("source") or "",
        }
        seg["category"] = category_of(app, seg["domain"])
        if include_titles:
            seg["window_title"] = meta.get("window_title") or ""
            seg["url"] = meta.get("url") or ""
        segments.append(seg)
    segments.sort(key=lambda x: x["start"])
    excluded["minutes"] = round(excluded["minutes"], 1)
    return segments, excluded


def merge_sessions(segments, gap_sec=120):
    """Merge adjacent same device+app(+domain) fragments into sessions."""
    sessions = []
    for seg in segments:
        last = sessions[-1] if sessions else None
        if last and last["device"] == seg["device"] and last["app_id"] == seg["app_id"] \
                and last["domain"] == seg["domain"] \
                and (seg["start"] - last["end"]).total_seconds() <= gap_sec:
            last["end"] = max(last["end"], seg["end"])
            last["minutes"] += seg["minutes"]
            last["segments"] += 1
        else:
            sessions.append({**seg, "segments": 1})
    return sessions


def union_minutes(segments):
    total, cur_s, cur_e = 0.0, None, None
    for seg in sorted(segments, key=lambda x: x["start"]):
        if cur_s is None or seg["start"] > cur_e:
            if cur_s is not None:
                total += (cur_e - cur_s).total_seconds() / 60
            cur_s, cur_e = seg["start"], seg["end"]
        else:
            cur_e = max(cur_e, seg["end"])
    if cur_s is not None:
        total += (cur_e - cur_s).total_seconds() / 60
    return total


def top_gaps(segments, start, end, min_minutes=30, limit=5):
    gaps, cursor = [], start
    for seg in sorted(segments, key=lambda x: x["start"]):
        if seg["start"] > cursor:
            gaps.append((cursor, seg["start"]))
        cursor = max(cursor, seg["end"])
    if end > cursor:
        gaps.append((cursor, end))
    out = [{"start": a.astimezone(TZ).isoformat(), "end": b.astimezone(TZ).isoformat(),
            "minutes": round((b - a).total_seconds() / 60, 1)}
           for a, b in gaps if (b - a).total_seconds() / 60 >= min_minutes]
    return sorted(out, key=lambda g: -g["minutes"])[:limit]


def aggregate(segments, key):
    totals = collections.Counter()
    for seg in segments:
        totals[seg[key]] += seg["minutes"]
    return [{"name": k, "minutes": round(v, 1)}
            for k, v in totals.most_common() if v >= 0.5]


BROWSER_APPS = {"Safari", "Yab", "Vivaldi", "Google Chrome", "Chrome", "Arc", "Brave", "Edge", "Firefox"}


def domain_coverage(segments):
    """Per-browser minutes with/without a captured domain (data-quality check)."""
    out = {}
    for seg in segments:
        if seg["name"] not in BROWSER_APPS:
            continue
        row = out.setdefault(seg["name"], {"with_domain": 0.0, "without_domain": 0.0})
        row["with_domain" if seg["domain"] else "without_domain"] += seg["minutes"]
    return {k: {kk: round(vv, 1) for kk, vv in v.items()} for k, v in sorted(out.items())}


def build(items, start, end, args):
    segments, excluded = normalize(items, start, end, args.include_system, args.include_titles)
    if getattr(args, "device", None):
        segments = [s for s in segments if s["device"] == args.device]
    sessions = merge_sessions(segments, args.merge_gap_sec)
    shown = [s for s in sessions if s["minutes"] >= args.min_minutes]
    timeline = []
    for s in shown:
        row = {
            "start": s["start"].astimezone(TZ).strftime("%m-%d %H:%M"),
            "end": s["end"].astimezone(TZ).strftime("%H:%M"),
            "minutes": round(s["minutes"], 1),
            "device": s["device"], "app": s["name"], "category": s["category"],
        }
        if s["domain"]:
            row["domain"] = s["domain"]
        if args.include_titles and s.get("window_title"):
            row["window_title"] = s["window_title"]
        timeline.append(row)
    return {
        "schema": SCHEMA,
        "range": {"from": start.astimezone(TZ).isoformat(), "to": end.astimezone(TZ).isoformat()},
        "source": {"calendar": "25 Screen Time", "events_fetched": len(items),
                   "excluded_system": excluded,
                   "note": "アプリ名は行動の足がかりであり、内容・目的の断定には使わない"},
        "summary": {
            "active_minutes_sum": round(sum(s["minutes"] for s in segments), 1),
            "wall_clock_minutes": round(union_minutes(segments), 1),
            "sessions": len(sessions),
            "devices": sorted({s["device"] for s in segments}),
        },
        "by_app": aggregate(segments, "name"),
        "by_category": aggregate(segments, "category"),
        "by_device": aggregate(segments, "device"),
        "by_domain": aggregate([s for s in segments if s["domain"]], "domain"),
        "domain_coverage": domain_coverage(segments),
        "gaps_over_30m": top_gaps(segments, start, min(end, dt.datetime.now(TZ))),
        "timeline": timeline,
    }


def _range_days(data):
    a = dt.datetime.fromisoformat(data["range"]["from"])
    b = dt.datetime.fromisoformat(data["range"]["to"])
    return (b - a).days


def _last_day(data):
    b = dt.datetime.fromisoformat(data["range"]["to"]) - dt.timedelta(days=1)
    return b.strftime("%Y-%m-%d")


def to_markdown(data):
    s = data["summary"]
    lines = [
        f"25 Screen Time {data['range']['from'][:10]}"
        + ("" if _range_days(data) == 1 else f"〜{_last_day(data)}"),
        f"実働（重なり除去）{s['wall_clock_minutes']:.0f}分 / 合計{s['active_minutes_sum']:.0f}分 / {s['sessions']}セッション / 除外システム{data['source']['excluded_system']['count']}件",
        "",
        "アプリ別: " + "、".join(f"{a['name']} {a['minutes']:.0f}分" for a in data["by_app"][:10]),
        "カテゴリ別: " + "、".join(f"{a['name']} {a['minutes']:.0f}分" for a in data["by_category"]),
        "デバイス別: " + "、".join(f"{a['name']} {a['minutes']:.0f}分" for a in data["by_device"]),
        "",
        "タイムライン:",
    ]
    for t in data["timeline"]:
        dom = f" ({t['domain']})" if t.get("domain") else ""
        lines.append(f"- {t['start']}–{t['end']} {t['app']}{dom} [{t['device']}] {t['minutes']:.0f}分")
    if data["gaps_over_30m"]:
        lines += ["", "30分以上の空白: " + "、".join(
            f"{g['start'][5:16]}–{g['end'][11:16]}（{g['minutes']:.0f}分）" for g in data["gaps_over_30m"])]
    return "\n".join(lines)


def main(argv=None):
    p = argparse.ArgumentParser(description="25 Screen Time 読み取り専用リーダー")
    p.add_argument("--date", help="対象日 YYYY-MM-DD（Asia/Tokyo）")
    p.add_argument("--from", dest="date_from", help="開始日 YYYY-MM-DD")
    p.add_argument("--to", dest="date_to", help="終了日 YYYY-MM-DD（含む）")
    p.add_argument("--format", choices=["json", "md"], default="json")
    p.add_argument("--min-minutes", type=float, default=1.0, help="タイムラインに出す最小セッション分数")
    p.add_argument("--merge-gap-sec", type=int, default=120, help="同一アプリ断片を束ねる許容間隔（秒）")
    p.add_argument("--device", help="デバイス名で絞る（例: mac）")
    p.add_argument("--include-system", action="store_true", help="Watch文字盤等のシステム系も含める")
    p.add_argument("--include-titles", action="store_true", help="ウィンドウタイトル/URLも出す（既定は出さない）")
    p.add_argument("--calendar-id", help="25 Screen Time のカレンダーID（既定はIDファイルから）")
    p.add_argument("--raw-file", help="取得済みevents JSONファイルから読む（テスト・オフライン用）")
    args = p.parse_args(argv)

    if args.date:
        day = dt.date.fromisoformat(args.date)
        start = dt.datetime.combine(day, dt.time.min, TZ)
        end = start + dt.timedelta(days=1)
    elif args.date_from and args.date_to:
        start = dt.datetime.combine(dt.date.fromisoformat(args.date_from), dt.time.min, TZ)
        end = dt.datetime.combine(dt.date.fromisoformat(args.date_to), dt.time.min, TZ) + dt.timedelta(days=1)
    else:
        p.error("--date か --from/--to のどちらかが必要です")

    if args.raw_file:
        data = json.loads(Path(args.raw_file).read_text())
        items = data.get("items") or data.get("events") or []
    else:
        items = fetch_events(calendar_id(args.calendar_id), start, end)

    result = build(items, start, end, args)
    print(to_markdown(result) if args.format == "md"
          else json.dumps(result, ensure_ascii=False, indent=1))
    return 0


if __name__ == "__main__":
    sys.exit(main())
