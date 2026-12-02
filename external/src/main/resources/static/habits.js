/*
 * 습관 잔디: 칸을 누르면 그 카드 아래에 그날 기록(날짜 · 상태 · 코멘트)을 보여 준다.
 * 폭에 맞게 최근 주만 보이는 것은 CSS 가 한다 (가로 스크롤 없음).
 */
(() => {
  document.querySelectorAll('.habit').forEach((card) => {
    const info = card.querySelector('.grass-info');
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
