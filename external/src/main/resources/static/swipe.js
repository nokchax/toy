/*
 * 휴대폰에서 좌우로 밀어 위쪽 메뉴 탭(가계부 · 캘린더 · 크롤)을 오간다.
 * - 왼쪽으로 밀면 다음 탭, 오른쪽으로 밀면 이전 탭. 끝 탭에서는 살짝 밀리다 돌아온다.
 * - 손가락을 따라 화면이 움직이고, 충분히 밀었거나 빠르게 튕기면 넘어간다.
 * - 세로 스크롤로 시작한 동작, 가로로 스크롤되는 영역 안에서 시작한 동작은 건드리지 않는다.
 */
(() => {
  const tabs = [...document.querySelectorAll('.topnav nav a')];
  const main = document.querySelector('main');
  if (tabs.length < 2 || !main) return;
  const current = tabs.findIndex((a) => a.classList.contains('active'));
  if (current < 0) return;

  // 휴대폰에서는 양옆 탭을 브라우저가 뒤에서 미리 그려 둔다 (Speculation Rules). 밀어 넘기면 바로 바뀐다.
  // 지원하지 않는 브라우저는 그냥 넘어간다
  const neighbors = [tabs[current - 1], tabs[current + 1]].filter(Boolean).map((a) => a.href);
  if (neighbors.length && matchMedia('(pointer: coarse)').matches && HTMLScriptElement.supports?.('speculationrules')) {
    const rules = document.createElement('script');
    rules.type = 'speculationrules';
    rules.textContent = JSON.stringify({ prerender: [{ source: 'list', urls: neighbors, eagerness: 'immediate' }] });
    document.head.append(rules);
  }

  const KEY = 'toy.swipe';
  const DECIDE = 10; // 이만큼 움직이면 가로 · 세로 중 어느 쪽인지 정한다 (px)
  const RATIO = 0.25; // 화면 폭의 이만큼 밀면 넘어간다
  const FLICK = 0.5; // 이보다 빠르게 튕기면 짧아도 넘어간다 (px/ms)

  // 앞 화면에서 밀어서 왔으면 밀린 쪽에서 들어온다
  const from = sessionStorage.getItem(KEY);
  sessionStorage.removeItem(KEY);
  // 미리 그려 둔 화면은 이미 다 그려져 있어 들어오는 애니메이션 없이 바로 보인다. 앞 화면이 남긴 표시만 지운다
  if (document.prerendering) document.addEventListener('prerenderingchange', () => sessionStorage.removeItem(KEY), { once: true });
  if (from === 'left' || from === 'right') {
    main.classList.add(from === 'left' ? 'enter-from-right' : 'enter-from-left');
    main.addEventListener('animationend', () => main.classList.remove('enter-from-right', 'enter-from-left'), { once: true });
  }
  // 뒤로 가기로 캐시에서 돌아오면 밀어 둔 화면을 되돌린다
  window.addEventListener('pageshow', () => reset(false));

  let start = null;
  let axis = null;
  let dx = 0;

  const scrollsSideways = (el) => {
    for (; el && el !== document.body; el = el.parentElement) {
      if (el.scrollWidth > el.clientWidth + 1 && /(auto|scroll)/.test(getComputedStyle(el).overflowX)) return true;
    }
    return false;
  };

  function reset(animate) {
    main.style.transition = animate ? 'transform .2s ease, opacity .2s ease' : '';
    main.style.transform = '';
    main.style.opacity = '';
  }

  document.addEventListener('touchstart', (e) => {
    if (e.touches.length !== 1 || scrollsSideways(e.target) || e.target.closest('input, textarea, select')) {
      start = null;
      return;
    }
    const t = e.touches[0];
    start = { x: t.clientX, y: t.clientY, time: e.timeStamp };
    axis = null;
    dx = 0;
  }, { passive: true });

  document.addEventListener('touchmove', (e) => {
    if (!start) return;
    const t = e.touches[0];
    const mx = t.clientX - start.x;
    const my = t.clientY - start.y;
    if (!axis) {
      if (Math.abs(mx) < DECIDE && Math.abs(my) < DECIDE) return;
      axis = Math.abs(mx) > Math.abs(my) * 1.2 ? 'x' : 'y';
    }
    if (axis !== 'x') return;
    dx = mx;
    const target = current + (dx < 0 ? 1 : -1);
    // 갈 탭이 없으면 덜 따라온다
    const shown = target < 0 || target >= tabs.length ? dx / 4 : dx;
    main.style.transition = 'none';
    main.style.transform = `translateX(${shown}px)`;
    main.style.opacity = String(1 - Math.min(Math.abs(shown) / window.innerWidth, 1) * 0.5);
  }, { passive: true });

  const end = (e) => {
    if (!start) return;
    const began = start;
    start = null;
    if (axis !== 'x') return;
    const target = current + (dx < 0 ? 1 : -1);
    const speed = Math.abs(dx) / Math.max(e.timeStamp - began.time, 1);
    const far = Math.abs(dx) > window.innerWidth * RATIO || speed > FLICK;
    if (!far || target < 0 || target >= tabs.length) {
      reset(true);
      return;
    }
    const left = dx < 0;
    sessionStorage.setItem(KEY, left ? 'left' : 'right');
    main.style.transition = 'transform .15s ease-in, opacity .15s ease-in';
    main.style.transform = `translateX(${left ? '-' : ''}${window.innerWidth}px)`;
    main.style.opacity = '0';
    setTimeout(() => { window.location.href = tabs[target].href; }, 120);
  };
  document.addEventListener('touchend', end, { passive: true });
  document.addEventListener('touchcancel', () => {
    if (start && axis === 'x') reset(true);
    start = null;
  }, { passive: true });
})();
