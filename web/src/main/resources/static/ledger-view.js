// 통계(ledger-stats.js)와 거르기(ledger-filter.js)가 함께 쓴다. 두 파일보다 먼저 읽는다.

function viewState() {
  const state = { date: null, filter: null };
  location.hash.slice(1).split('&').forEach((part) => {
    const m = /^([dtc])-(.+)$/.exec(part);
    if (!m) return;
    let value;
    try { value = decodeURIComponent(m[2]); } catch (e) { return; }
    const exists = (selector, attr) => [...document.querySelectorAll(selector)].some((e) => e.dataset[attr] === value);
    if (m[1] === 'd' && /^\d{4}-\d{2}-\d{2}$/.test(value) && exists('#ledger-cal .cal-day[data-date]', 'date')) state.date = value;
    if (m[1] === 't' && exists('#tag-legend .row[data-tag]', 'tag')) state.filter = { kind: 'tag', value };
    if (m[1] === 'c' && exists('.ledger-day .item[data-cat]', 'cat')) state.filter = { kind: 'cat', value };
  });
  return state;
}

function isFilter(filter, kind, value) {
  return !!filter && filter.kind === kind && filter.value === value;
}

function renderCalendar() {
  const totals = shownTotalsByDate();
  document.querySelectorAll('#ledger-cal .cal-day[data-date]').forEach((cell) => {
    const v = totals.get(cell.dataset.date) || 0;
    cell.querySelector('.spent').textContent = v > 0 ? cellAmount(v) : '';
    cell.classList.toggle('has', v > 0);
  });
}

function shownTotalsByDate() {
  const totals = new Map();
  document.querySelectorAll('.ledger-day .item[data-krw]').forEach((item) => {
    if (item.hidden || item.classList.contains('stats-off')) return;
    const date = item.closest('.ledger-day').dataset.date;
    totals.set(date, (totals.get(date) || 0) + Number(item.dataset.krw));
  });
  return totals;
}

function cellAmount(won) {
  return won >= 1000000 ? `${Math.floor(won / 10000).toLocaleString('ko-KR')}만` : Math.round(won).toLocaleString('ko-KR');
}
