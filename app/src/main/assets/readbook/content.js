(() => {
  let lastSent = "";
  let timer = null;

  function sendPageText() {
    try {
      const root = document.querySelector("article, main, [role='main']") || document.body;
      if (!root) return;
      const text = (root.innerText || "").replace(/\\n{3,}/g, "\\n\\n").trim();
      if (!text || text === lastSent) return;
      lastSent = text;
      browser.runtime.sendNativeMessage("browser", {
        type: "READBOOK_PAGE",
        title: document.title || location.hostname,
        text: text.slice(0, 500000)
      });
    } catch (e) {
      // Some restricted pages do not permit content-script messaging.
    }
  }

  sendPageText();
  const observer = new MutationObserver(() => {
    clearTimeout(timer);
    timer = setTimeout(sendPageText, 1200);
  });
  if (document.documentElement) {
    observer.observe(document.documentElement, { childList: true, subtree: true, characterData: true });
  }
  window.addEventListener("load", () => setTimeout(sendPageText, 500));
})();