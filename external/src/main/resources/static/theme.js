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
    } catch (e) {}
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
