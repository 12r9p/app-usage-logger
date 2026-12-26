// 前面タブのドメインだけをローカルエージェントへ送る。URL全体やページ内容は送らない。
async function report() {
  try {
    const [tab] = await chrome.tabs.query({ active: true, lastFocusedWindow: true });
    if (!tab || !tab.url) return;
    const url = new URL(tab.url);
    if (!/^https?:$/.test(url.protocol)) return;
    await fetch("http://127.0.0.1:8765/domain", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ domain: url.hostname, path: url.pathname, url: tab.url })
    });
  } catch (e) { /* エージェント停止中は無視する */ }
}
chrome.tabs.onActivated.addListener(report);
chrome.tabs.onUpdated.addListener((id, info, tab) => { if (tab.active && info.url) report(); });
chrome.windows.onFocusChanged.addListener(report);
setInterval(report, 10000);
report();
