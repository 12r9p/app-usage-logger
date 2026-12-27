# DESIGN.md — Material Design 3 / Material You

参照: Material Design 3（Material You）のDESIGN.md系資料。
トーナルカラーロール、大きな角丸、ピル型ボタン、色による階層表現が特徴。

## トークン
- 色は壁紙由来のダイナミックカラー（system_accent / system_neutral）を使う。固定色は使わない。
- 背景: surface（system_neutral1_50）、カード: primaryContainer相当（system_accent1_50）
- 主要ボタン: primary（system_accent1_600）＋白文字、ピル型（角丸28dp）、高さ56dp
- カード角丸: 24〜28dp。影ではなく色の濃淡で階層を作る。
- 文字: 表示は大きく（合計時間32sp）、見出し20sp、本文14sp、補助12sp。
- 余白は8dpグリッド。画面端20dp、カード内20dp、要素間12dp。

## 画面構成
1. ヘッダー（アプリ名＋記録状態）
2. 今日の合計カード（合計時間、時間帯グラフ、アプリ別上位）
3. タイムライン（直近の区間を新しい順）
4. 状態カード（キュー、最終イベント、送信結果）
5. 設定（認証情報、ボタン群）
