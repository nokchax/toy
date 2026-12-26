(() => {
  const root = document.documentElement;
  const themeColor = document.querySelector('meta[name="theme-color"]');

  // 휴대폰 상태 표시줄 색을 지금 테마의 바탕색에 맞춘다. 색은 style.css 의 --bg 만 안다
  const syncThemeColor = () => {
    const background = getComputedStyle(root).getPropertyValue('--bg').trim();
    if (background) themeColor.content = background;
  };

  syncThemeColor();
  new MutationObserver(syncThemeColor).observe(root, { attributeFilter: ['data-theme', 'data-mode'] });
  matchMedia('(prefers-color-scheme: dark)').addEventListener('change', syncThemeColor);

  navigator.serviceWorker?.register('/sw.js').catch((e) => console.warn('service worker 등록 실패', e));
})();
