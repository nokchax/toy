(() => {
  const root = document.getElementById('ledger-stats');
  if (!root || !root.dataset.stats) return;
  const data = JSON.parse(root.dataset.stats);
  const months = data.months;
  const current = months[months.length - 1];
  const previous = months[months.length - 2];
  if (!current) return;

  const STORE = 'toy.ledger.statsOff';
  const off = new Set(load());
  const open = new Set();
  let offOpen = false;

  function load() {
    try {
      const v = JSON.parse(localStorage.getItem(STORE) || '[]');
      return Array.isArray(v) ? v.filter((k) => typeof k === 'string') : [];
    } catch (e) {
      return [];
    }
  }

  function save() {
    try { localStorage.setItem(STORE, JSON.stringify([...off])); } catch (e) {}
  }

  const won = (n) => `${Math.round(n).toLocaleString('ko-KR')}원`;
  const pct = (part, whole) => (whole > 0 ? Math.round((part / whole) * 100) : 0);
  const share = (part, whole) => (whole > 0 ? Math.min(1, Math.max(0, part / whole)) : 0);
  const positiveSum = (amounts) => amounts.reduce((a, v) => a + Math.max(0, v), 0);
  const label = (g) => (g.minor ? `${g.major} > ${g.minor}` : g.major);
  const included = (m) => m.groups.filter((g) => !off.has(g.key));
  const sum = (groups) => groups.reduce((a, g) => a + g.amount, 0);
  const untagged = (g) => g.amount - (g.tagged || 0);

  function el(tag, className, text) {
    const e = document.createElement(tag);
    if (className) e.className = className;
    if (text != null) e.textContent = text;
    return e;
  }

  function toggle(key) {
    if (off.has(key)) off.delete(key); else off.add(key);
    save();
    render();
  }

  function switchButton(key, on, name) {
    const b = el('button', 'switch');
    b.type = 'button';
    b.setAttribute('role', 'switch');
    b.setAttribute('aria-checked', String(on));
    b.setAttribute('aria-label', `${name} 통계에 ${on ? '넣음' : '뺌'}`);
    b.addEventListener('click', () => toggle(key));
    return b;
  }

  function renderHero() {
    const total = sum(included(current));
    const count = current.count - current.groups.filter((g) => off.has(g.key)).reduce((a, g) => a + g.count, 0);
    document.getElementById('stat-total').textContent = won(total);

    const sub = document.getElementById('stat-sub');
    sub.replaceChildren(el('span', null, `${count}건 · 하루 평균 ${won(total / data.days)}`));
    const prev = previous ? sum(included(previous)) : 0;
    if (prev > 0) {
      const diff = total - prev;
      const p = pct(Math.abs(diff), prev);
      const text = diff > 0 ? `${won(diff)} 더 썼어요 (▲${p}%)` : diff < 0 ? `${won(-diff)} 덜 썼어요 (▼${p}%)` : '똑같이 썼어요';
      sub.append(' · 지난달보다 ', el('span', diff > 0 ? 'bad' : 'good', text));
    }
    if (current.unconverted > 0) {
      sub.append(el('br'), el('span', 'faint', `환산 전 외화 ${current.unconverted}건은 합계에서 빠졌어요`));
    }
  }

  function spending() {
    const byMajor = new Map();
    current.groups.forEach((g) => {
      if (!byMajor.has(g.major)) byMajor.set(g.major, []);
      byMajor.get(g.major).push(g);
    });
    const majors = [...byMajor.entries()]
      .map(([major, groups]) => ({
        major,
        groups: groups.sort((a, b) => untagged(b) - untagged(a)),
        amount: groups.filter((g) => !off.has(g.key)).reduce((a, g) => a + untagged(g), 0),
        refunded: groups.filter((g) => !off.has(g.key)).reduce((a, g) => a + g.refunded, 0),
      }))
      .sort((a, b) => b.amount - a.amount);
    const tagged = included(current).reduce((a, g) => a + (g.tagged || 0), 0);
    return {
      majors: majors.filter((m) => m.amount > 0 || m.refunded > 0),
      tagged,
      whole: positiveSum([tagged, ...majors.map((m) => m.amount)]),
    };
  }

  const refundNote = (refunded, suffix = '') => (refunded > 0 ? [el('span', 'refund-note', `환급 ${won(refunded)}${suffix}`)] : []);

  function renderLegend() {
    const legend = document.getElementById('stat-legend');
    const stack = document.getElementById('stat-stack');
    if (!legend || !stack) return;
    document.getElementById('stat-hint').hidden = false;

    const { majors, tagged, whole } = spending();
    const tagSeg = [];
    if (tagged > 0) {
      const s = el('span', 'tag-seg');
      s.style.width = `${share(tagged, whole) * 100}%`;
      s.title = `태그 ${pct(tagged, whole)}%`;
      tagSeg.push(s);
    }
    stack.replaceChildren(...tagSeg, ...majors.filter((m) => m.amount > 0).map((m, i) => {
      const s = el('span', `c${Math.min(i + 1, 5)}`);
      s.style.width = `${share(m.amount, whole) * 100}%`;
      s.title = `${m.major} ${pct(m.amount, whole)}%`;
      return s;
    }));

    legend.replaceChildren(...majors.map((m, i) => {
      const box = el('div', 'share');
      const row = el('button', 'row');
      row.type = 'button';
      row.setAttribute('aria-expanded', String(open.has(m.major)));
      const name = el('span', 'name');
      name.append(el('span', null, m.major), ' ', el('span', 'sub', m.groups.filter((g) => g.minor && !off.has(g.key) && (untagged(g) > 0 || g.refunded > 0)).map((g) => g.minor).join(' · ')), ...refundNote(m.refunded, ' 뺌'));
      row.append(el('span', `dot c${Math.min(i + 1, 5)}`), name, el('span', 'amount', won(m.amount)), el('span', 'pct', `${Math.round(share(m.amount, whole) * 100)}%`));
      row.addEventListener('click', () => {
        if (open.has(m.major)) open.delete(m.major); else open.add(m.major);
        renderLegend();
      });
      box.append(row);

      if (open.has(m.major)) {
        const minors = el('div', 'minors');
        const { filter } = viewState();
        const minorWhole = positiveSum(m.groups.filter((g) => !off.has(g.key)).map(untagged));
        m.groups.forEach((g) => {
          const on = !off.has(g.key);
          const minorPct = Math.round(share(untagged(g), minorWhole) * 100);
          const picked = isFilter(filter, 'cat', g.key);
          const line = el('div', `minor${on ? '' : ' off'}${picked ? ' picked' : ''}`);
          line.dataset.cat = g.key;
          line.tabIndex = 0;
          line.setAttribute('role', 'button');
          line.setAttribute('aria-pressed', String(picked));
          const track = el('span', 'track');
          const fill = el('span', 'fill');
          fill.style.width = `${on ? minorPct : 0}%`;
          track.append(fill);
          const minorName = el('span', 'mname', g.minor || '소분류 없음');
          minorName.append(...refundNote(g.refunded));
          line.append(
            minorName,
            track,
            el('span', 'mamount', won(untagged(g))),
            el('span', 'mpct', on ? `${minorPct}%` : '뺌'),
            switchButton(g.key, on, label(g)),
          );
          minors.append(line);
        });
        box.append(minors);
      }
      return box;
    }));
  }

  function renderTags() {
    const box = document.getElementById('tag-legend');
    if (!box) return;
    const { whole } = spending();
    const byTag = new Map();
    document.querySelectorAll('.ledger-day .item[data-tags][data-krw]').forEach((item) => {
      if (off.has(item.dataset.statsKey)) return;
      new Set(item.dataset.tags.split(' ').filter(Boolean)).forEach((tag) => {
        const t = byTag.get(tag) || { amount: 0, count: 0 };
        t.amount += Number(item.dataset.krw);
        t.count += 1;
        byTag.set(tag, t);
      });
    });
    const { filter } = viewState();
    const rows = [...byTag.entries()]
      .sort((a, b) => b[1].amount - a[1].amount || a[0].localeCompare(b[0]))
      .map(([tag, t]) => {
        const row = el('a', isFilter(filter, 'tag', tag) ? 'row picked' : 'row');
        row.href = `#t-${encodeURIComponent(tag)}`;
        row.dataset.tag = tag;
        const ratio = share(t.amount, whole);
        const track = el('span', 'tag-track');
        const fill = el('span', 'tag-fill');
        fill.style.width = `${ratio * 100}%`;
        track.append(fill);
        const name = el('span', 'name');
        name.append(el('span', 'tag-pill', `🔖 ${tag}`), ' ', el('span', 'sub', `${t.count}건`), track);
        row.append(el('span', 'dot tag-dot'), name, el('span', 'amount', won(t.amount)), el('span', 'pct', `${Math.round(ratio * 100)}%`));
        return row;
      });
    box.replaceChildren(...rows);
    box.hidden = rows.length === 0;
    const divider = document.getElementById('tag-divider');
    const legend = document.getElementById('stat-legend');
    if (divider) divider.hidden = rows.length === 0 || !legend || legend.children.length === 0;
  }

  function renderOffList() {
    const list = document.getElementById('stat-off-list');
    list.hidden = off.size === 0;
    if (off.size === 0) return;
    const amounts = new Map(current.groups.map((g) => [g.key, g]));
    const amount = sum(current.groups.filter((g) => off.has(g.key)));

    const head = el('button', 'off-head');
    head.type = 'button';
    head.setAttribute('aria-expanded', String(offOpen));
    head.append(el('span', null, `통계에서 뺀 분류 ${off.size}개 · 이 달 ${won(amount)}`), el('span', 'chevron', offOpen ? '접기' : '펼치기'));
    head.addEventListener('click', () => { offOpen = !offOpen; renderOffList(); });
    if (!offOpen) {
      list.replaceChildren(head);
      return;
    }

    const rows = [...off].sort().map((key) => {
      const g = amounts.get(key) || { key, major: key.split('>')[0], minor: key.split('>')[1] || null, amount: 0 };
      const line = el('div', 'minor off');
      line.append(el('span', 'mname', label(g)), el('span', 'mamount', won(g.amount)), switchButton(key, false, label(g)));
      return line;
    });
    list.replaceChildren(head, el('div', 'faint', '스위치를 켜면 다시 넣어요'), ...rows);
  }

  function renderMonths() {
    const values = new Map(months.map((m, i) => [i, sum(included(m))]));
    const max = Math.max(1, ...values.values());
    const rows = [...document.querySelectorAll('#stat-months .bar-row')];
    rows.forEach((row, j) => {
      const v = values.get(months.length - 1 - j);
      if (v == null) return;
      row.querySelector('.fill').style.width = `${Math.min(100, Math.max(0, (v / max) * 100))}%`;
      row.querySelector('.value').textContent = won(v);
    });
    document.getElementById('stat-months-note').hidden = off.size === 0;
  }

  function renderPayments() {
    document.querySelectorAll('.item[data-stats-key]').forEach((item) => {
      item.classList.toggle('stats-off', off.has(item.dataset.statsKey));
    });
  }

  function render() {
    renderHero();
    renderLegend();
    renderTags();
    renderOffList();
    renderMonths();
    renderPayments();
    renderCalendar();
  }

  const start = viewState().filter;
  if (start && start.kind === 'cat') open.add(start.value.split('>')[0]);
  render();
})();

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
  const totals = new Map();
  const refundDates = new Set();
  document.querySelectorAll('.ledger-day .item[data-krw]').forEach((item) => {
    if (item.hidden || item.classList.contains('stats-off')) return;
    const date = item.closest('.ledger-day').dataset.date;
    totals.set(date, (totals.get(date) || 0) + Number(item.dataset.krw));
    if (item.classList.contains('refund')) refundDates.add(date);
  });
  document.querySelectorAll('#ledger-cal .cal-day[data-date]').forEach((cell) => {
    const v = totals.get(cell.dataset.date) || 0;
    const refunded = refundDates.has(cell.dataset.date);
    const shown = v > 0 || refunded;
    cell.querySelector('.spent').textContent = shown ? `${v < 0 ? '+' : ''}${cellAmount(Math.abs(v))}` : '';
    cell.classList.toggle('has', shown);
    cell.classList.toggle('refund', refunded && v < 0);
  });
}

function cellAmount(won) {
  return won >= 1000000 ? `${Math.floor(won / 10000).toLocaleString('ko-KR')}만` : Math.round(won).toLocaleString('ko-KR');
}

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
  const filterName = (filter) => {
    if (filter.kind === 'tag') return `🔖 ${filter.value}`;
    const [major, minor] = filter.value.split('>');
    return `${major} > ${minor || '소분류 없음'}`;
  };

  function show(scroll) {
    const { date, filter } = viewState();
    const filtered = !!(date || filter);
    cal.classList.toggle('filtered', !!filter);
    cal.querySelectorAll('.cal-day').forEach((c) => c.classList.toggle('picked', !!date && c.dataset.date === date));
    if (tags) tags.querySelectorAll('.row[data-tag]').forEach((r) => r.classList.toggle('picked', isFilter(filter, 'tag', r.dataset.tag)));
    if (legend) {
      legend.querySelectorAll('.minor[data-cat]').forEach((line) => {
        line.classList.toggle('picked', isFilter(filter, 'cat', line.dataset.cat));
        line.setAttribute('aria-pressed', String(isFilter(filter, 'cat', line.dataset.cat)));
      });
    }
    payments.classList.toggle('filtered', filtered);
    payments.querySelectorAll('.ledger-day').forEach((d) => {
      let visible = 0;
      d.querySelectorAll('.item').forEach((item) => {
        item.hidden = !matches(item, filter);
        if (!item.hidden) visible++;
      });
      d.hidden = (!!date && d.dataset.date !== date) || visible === 0;
    });
    if (more) more.open = filtered ? true : moreOpen;
    all.hidden = !filtered;
    const day = date && payments.querySelector(`.ledger-day[data-date="${date}"] .day`);
    const name = [day && day.textContent, filter && filterName(filter)].filter(Boolean).join(' · ');
    title.textContent = name ? `${name} 결제` : '결제 내역';
    renderCalendar();
    if (filtered && scroll && payments.getBoundingClientRect().top > window.innerHeight * 0.6) {
      payments.scrollIntoView({ behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth', block: 'start' });
    }
  }

  function go({ date, filter }) {
    const parts = [];
    if (filter) parts.push(`${filter.kind === 'tag' ? 't' : 'c'}-${encodeURIComponent(filter.value)}`);
    if (date) parts.push(`d-${date}`);
    history.pushState(null, '', parts.length ? `#${parts.join('&')}` : location.pathname + location.search);
    show(true);
  }

  function pick(next) {
    const { date, filter } = viewState();
    const picked = isFilter(filter, next.kind, next.value) ? null : next;
    const keep = !!date && [...payments.querySelectorAll(`.ledger-day[data-date="${date}"] .item`)].some((item) => matches(item, picked));
    go({ date: keep ? date : null, filter: picked });
  }

  cal.addEventListener('click', (e) => {
    const cell = e.target.closest('.cal-day[data-date]');
    if (!cell) return;
    e.preventDefault();
    const { date, filter } = viewState();
    if (filter && !cell.classList.contains('has') && date !== cell.dataset.date) return;
    go({ date: date === cell.dataset.date ? null : cell.dataset.date, filter });
  });
  if (tags) {
    tags.addEventListener('click', (e) => {
      const row = e.target.closest('.row[data-tag]');
      if (!row) return;
      e.preventDefault();
      pick({ kind: 'tag', value: row.dataset.tag });
    });
  }
  if (legend) {
    const pickLine = (line) => pick({ kind: 'cat', value: line.dataset.cat });
    legend.addEventListener('click', (e) => {
      const line = e.target.closest('.minor[data-cat]');
      if (!line || e.target.closest('.switch')) return;
      pickLine(line);
    });
    legend.addEventListener('keydown', (e) => {
      const line = e.target.closest('.minor[data-cat]');
      if (!line || e.target !== line || (e.key !== 'Enter' && e.key !== ' ')) return;
      e.preventDefault();
      pickLine(line);
    });
  }
  all.addEventListener('click', () => go({ date: null, filter: null }));
  if (more) more.addEventListener('toggle', () => { const s = viewState(); if (!s.date && !s.filter) moreOpen = more.open; });
  window.addEventListener('popstate', () => show(false));
  show(false);
})();
