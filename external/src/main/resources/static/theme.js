/*
 * 테마 화면: 카드를 누르면 테마, 위 버튼으로 밝기(기기 설정 · 밝게 · 어둡게)를 바꾼다.
 * 고른 것은 localStorage(toy.theme · toy.mode)에 두고 <html data-theme · data-mode> 에 바로 넣는다.
 * 카푸치노 · 도쿄 나이트처럼 밝기가 정해진 테마(카드의 data-fixed)는 밝기 설정과 상관없이 그 밝기로 보인다.
 * 다른 화면은 head 의 스크립트가 같은 값을 읽는다.
 */
(() => {
  const root = document.documentElement;
  const cards = [...document.querySelectorAll('.theme-card')];
  const modes = [...document.querySelectorAll('.mode-pick input')];
  const title = document.getElementById('theme-name');

  const read = (key) => {
    try { return localStorage.getItem(key); } catch (e) { return null; }
  };
  const save = (key, value) => {
    try {
      if (value) localStorage.setItem(key, value); else localStorage.removeItem(key);
    } catch (e) { /* 저장할 수 없으면 이 화면에만 적용 */ }
  };

  let mode = read('toy.mode') || '';

  const apply = () => {
    const card = cards.find((c) => c.dataset.theme === root.dataset.theme);
    const effective = (card && card.dataset.fixed) || mode;
    if (effective) root.dataset.mode = effective; else delete root.dataset.mode;
  };

  const show = () => {
    const theme = root.dataset.theme || 'indigo';
    const current = cards.find((c) => c.dataset.theme === theme);
    cards.forEach((c) => c.classList.toggle('current', c === current));
    if (current) title.textContent = current.dataset.name;
    modes.forEach((m) => { m.checked = m.value === mode; });
    document.querySelector('.mode-pick').classList.toggle('dim', !!(current && current.dataset.fixed));
  };

  cards.forEach((card) => card.addEventListener('click', () => {
    root.dataset.theme = card.dataset.theme;
    save('toy.theme', card.dataset.theme);
    apply();
    show();
  }));

  modes.forEach((m) => m.addEventListener('change', () => {
    mode = m.value;
    save('toy.mode', mode);
    apply();
    show();
  }));

  show();
})();
