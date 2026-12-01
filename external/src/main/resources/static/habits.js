/*
 * 습관 잔디: 칸을 누르면 그 카드 아래에 그날 기록(날짜 · 상태 · 코멘트)을 보여 주고,
 * 가로로 넘치면 최근 주(오른쪽 끝)가 보이게 스크롤해 둔다.
 */
(() => {
  document.querySelectorAll('.habit').forEach((card) => {
    const info = card.querySelector('.grass-info');
    const scroll = card.querySelector('.grass-scroll');
    if (scroll) scroll.scrollLeft = scroll.scrollWidth;
    card.querySelectorAll('.grass span[data-info]').forEach((cell) => {
      cell.addEventListener('click', () => {
        card.querySelectorAll('.grass .picked').forEach((p) => p.classList.remove('picked'));
        cell.classList.add('picked');
        info.textContent = cell.dataset.info;
        info.classList.remove('faint');
      });
    });
  });
})();
