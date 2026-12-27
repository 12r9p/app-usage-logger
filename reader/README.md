# 25 Screen Time 読み取り専用リーダー

Museが「佐藤が何をしていたか」の足がかりとして25番カレンダーを使うための入口。
生イベントを直接読まず、このプログラムの整形済み出力だけを使う。

## 使い方

```bash
python3 reader/screen_time_reader.py --date 2026-12-27            # JSON
python3 reader/screen_time_reader.py --date 2026-12-27 --format md
python3 reader/screen_time_reader.py --from 2026-12-25 --to 2026-12-27 --min-minutes 5
```

- 読み取り専用。カレンダーへは一切書かない。
- カレンダーIDは `~/workspace/life/calendar-ids-2026-12-21.json` の `25` から読む
  （`--calendar-id` / 環境変数 `SCREEN_TIME_CALENDAR_ID` で上書き可）。
- 上限エラー時は再試行せず終了する。

## 整形内容

- システム系（Watch文字盤、SpringBoard、認証UI等）を除外し、件数と分数だけ報告する
- 同一デバイス・同一アプリの近接断片をセッションへ束ねる（既定120秒以内）
- アプリ名を日本語表示名へ変換し、カテゴリ（SNS/動画/AI/仕事・開発/コミュニケーション/その他）を付ける
- 合計分数と、複数デバイス重なりを除去した実働分数を分けて出す
- 30分以上の空白（記録なし区間）を出す
- ウィンドウタイトルとURLは既定で出さない（`--include-titles` のときだけ）

## 育て方

欲しいデータが取れない質問が来たら、その場しのぎの集計をせず、
ここへフィールドやオプションを追加してテストを足す。
出力スキーマは `screen-time-reader/v1`。互換を壊す変更では版を上げる。

## 注意

アプリ名は行動の足がかりであり、内容や目的の断定には使わない。
予定（00・02・03・04）、27 Project Work、Obsidianジャーナルと組み合わせて判断する。
