/*
 * 테마 화면: 카드를 누르면 테마, 위 버튼으로 밝기(기기 설정 · 밝게 · 어둡게)를 바꾼다.
 * 고른 것은 localStorage(toy.theme · toy.mode)에 두고 <html data-theme · data-mode> 에 바로 넣는다.
 * 다른 화면은 head 의 스크립트가 같은 값을 읽는다.
 */
(() => {
  const root = document.documentElement;
  const cards = [...document.querySelectorAll('.theme-card')];
  const modes = [...document.querySelectorAll('.mode-pick input')];
  const title = document.getElementById('theme-name');

  const save = (key, value) => {
    try {
      if (value) localStorage.setItem(key, value); else localStorage.removeItem(key);
    } catch (e) { /* 저장할 수 없으면 이 화면에만 적용 */ }
  };

  const show = () => {
    const theme = root.dataset.theme || 'indigo';
    cards.forEach((c) => c.classList.toggle('current', c.dataset.theme === theme));
    const current = cards.find((c) => c.dataset.theme === theme);
    if (current) title.textContent = current.dataset.name;
    modes.forEach((m) => { m.checked = m.value === (root.dataset.mode || ''); });
  };

  cards.forEach((card) => card.addEventListener('click', () => {
    root.dataset.theme = card.dataset.theme;
    save('toy.theme', card.dataset.theme);
    show();
  }));

  modes.forEach((m) => m.addEventListener('change', () => {
    if (m.value) root.dataset.mode = m.value; else delete root.dataset.mode;
    save('toy.mode', m.value);
    show();
  }));

  show();
})();
