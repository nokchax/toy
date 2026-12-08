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
