// 고른 날짜 · 태그 · 분류로 결제 내역을 거른다. 고른 것은 주소의 # 뒤에 둔다.
(() => {
  const cal = document.getElementById('ledger-cal');
  const payments = document.getElementById('payments');
  if (!cal || !payments) return;
  const tags = document.getElementById('tag-legend');
  const legend = document.getElementById('stat-legend');
  const title = document.getElementById('payments-title');
  const all = document.getElementById('payments-all');
  const more = payments.querySelector('details.more');
  let moreOpen = more ? more.open : false;

  const matches = (item, filter) => !filter
    || (filter.kind === 'tag' ? (item.dataset.tags || '').split(' ').includes(filter.value) : item.dataset.cat === filter.value);

  cal.addEventListener('click', pickDay);
  if (tags) tags.addEventListener('click', pickTag);
  if (legend) {
    legend.addEventListener('click', pickMinor);
    legend.addEventListener('keydown', pickMinorByKey);
  }
  all.addEventListener('click', () => go({ date: null, filter: null }));
  if (more) more.addEventListener('toggle', rememberMore);
  window.addEventListener('popstate', () => show(false));
  show(false);

  function show(scroll) {
    const { date, filter } = viewState();
    const filtered = !!(date || filter);
    markPicked(date, filter);
    filterPayments(date, filter);
    payments.classList.toggle('filtered', filtered);
    if (more) more.open = filtered ? true : moreOpen;
    all.hidden = !filtered;
    title.textContent = titleOf(date, filter);
    renderCalendar();
    if (filtered && scroll) scrollToPayments();
  }

  function markPicked(date, filter) {
    cal.classList.toggle('filtered', !!filter);
    cal.querySelectorAll('.cal-day').forEach((c) => c.classList.toggle('picked', !!date && c.dataset.date === date));
    if (tags) tags.querySelectorAll('.row[data-tag]').forEach((r) => r.classList.toggle('picked', isFilter(filter, 'tag', r.dataset.tag)));
    if (!legend) return;
    legend.querySelectorAll('.minor[data-cat]').forEach((line) => {
      const picked = isFilter(filter, 'cat', line.dataset.cat);
      line.classList.toggle('picked', picked);
      line.setAttribute('aria-pressed', String(picked));
    });
  }

  function filterPayments(date, filter) {
    payments.querySelectorAll('.ledger-day').forEach((d) => {
      const items = [...d.querySelectorAll('.item')];
      items.forEach((item) => { item.hidden = !matches(item, filter); });
      d.hidden = (!!date && d.dataset.date !== date) || items.every((item) => item.hidden);
    });
  }

  function titleOf(date, filter) {
    const day = date && payments.querySelector(`.ledger-day[data-date="${date}"] .day`);
    const name = [day && day.textContent, filter && filterName(filter)].filter(Boolean).join(' · ');
    return name ? `${name} 결제` : '결제 내역';
  }

  function filterName(filter) {
    if (filter.kind === 'tag') return `🔖 ${filter.value}`;
    const [major, minor] = filter.value.split('>');
    return `${major} > ${minor || '소분류 없음'}`;
  }

  /** 결제 내역이 화면 아래쪽에 있을 때만 */
  function scrollToPayments() {
    if (payments.getBoundingClientRect().top <= window.innerHeight * 0.6) return;
    const reduced = matchMedia('(prefers-reduced-motion: reduce)').matches;
    payments.scrollIntoView({ behavior: reduced ? 'auto' : 'smooth', block: 'start' });
  }

  function go({ date, filter }) {
    const parts = [];
    if (filter) parts.push(`${filter.kind === 'tag' ? 't' : 'c'}-${encodeURIComponent(filter.value)}`);
    if (date) parts.push(`d-${date}`);
    history.pushState(null, '', parts.length ? `#${parts.join('&')}` : location.pathname + location.search);
    show(true);
  }

  /** 고른 것을 다시 누르면 푼다. 날짜는 그 날에 맞는 결제가 있을 때만 남긴다 */
  function pick(next) {
    const { date, filter } = viewState();
    const picked = isFilter(filter, next.kind, next.value) ? null : next;
    const keep = !!date && [...payments.querySelectorAll(`.ledger-day[data-date="${date}"] .item`)].some((item) => matches(item, picked));
    go({ date: keep ? date : null, filter: picked });
  }

  function pickDay(e) {
    const cell = e.target.closest('.cal-day[data-date]');
    if (!cell) return;
    e.preventDefault();
    const { date, filter } = viewState();
    if (filter && !cell.classList.contains('has') && date !== cell.dataset.date) return;
    go({ date: date === cell.dataset.date ? null : cell.dataset.date, filter });
  }

  function pickTag(e) {
    const row = e.target.closest('.row[data-tag]');
    if (!row) return;
    e.preventDefault();
    pick({ kind: 'tag', value: row.dataset.tag });
  }

  function pickMinor(e) {
    const line = e.target.closest('.minor[data-cat]');
    if (!line || e.target.closest('.switch')) return;
    pick({ kind: 'cat', value: line.dataset.cat });
  }

  function pickMinorByKey(e) {
    const line = e.target.closest('.minor[data-cat]');
    if (!line || e.target !== line || (e.key !== 'Enter' && e.key !== ' ')) return;
    e.preventDefault();
    pick({ kind: 'cat', value: line.dataset.cat });
  }

  /** 거르는 동안 펼친 것은 기억하지 않는다 */
  function rememberMore() {
    const { date, filter } = viewState();
    if (!date && !filter) moreOpen = more.open;
  }
})();
