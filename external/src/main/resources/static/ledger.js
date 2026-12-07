/*
 * 가계부 통계에서 분류 빼기: 분류를 누르면 소분류와 비율이 펼쳐지고, 스위치로 그 소분류를 통계에서 뺀다.
 * 뺀 분류는 이 브라우저에만 둔다 (localStorage). 결제 · 분류 데이터는 그대로이고 봇 · MCP 통계에는 영향이 없다.
 * 합계 · 건수 · 하루 평균 · 지난달 대비 · 분류 비중 · 달마다 막대를 서버가 준 분류별 합계(data-stats)로 다시 계산한다.
 * 분류 줄은 태그가 붙은 결제를 뺀 금액(amount - tagged)이고, 태그 줄은 결제 줄(data-tags · data-krw)로 다시 낸다.
 * 뺀 분류의 결제는 합계처럼 태그 줄에서도 빠진다. 비율 · 막대는 모두 (뺀 분류를 뺀) 이 달 합계 대비
 */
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
    try { localStorage.setItem(STORE, JSON.stringify([...off])); } catch (e) { /* 저장 못 해도 이번 화면에는 반영 */ }
  }

  const won = (n) => `${Math.round(n).toLocaleString('ko-KR')}원`;
  const pct = (part, whole) => (whole > 0 ? Math.round((part / whole) * 100) : 0);
  const label = (g) => (g.minor ? `${g.major} > ${g.minor}` : g.major);
  const included = (m) => m.groups.filter((g) => !off.has(g.key));
  const sum = (groups) => groups.reduce((a, g) => a + g.amount, 0);
  /** 분류 줄에 보일 몫: 태그가 붙은 결제는 위 태그 줄로 따로 보이므로 뺀다 */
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

  function renderLegend() {
    const legend = document.getElementById('stat-legend');
    const stack = document.getElementById('stat-stack');
    if (!legend || !stack) return;
    document.getElementById('stat-hint').hidden = false;

    const total = sum(included(current));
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
      }))
      .filter((m) => m.amount > 0)
      .sort((a, b) => b.amount - a.amount);

    // 막대 맨 앞은 태그 몫 (태그 붙은 결제를 한 번씩)
    const tagged = included(current).reduce((a, g) => a + (g.tagged || 0), 0);
    const tagSeg = [];
    if (tagged > 0) {
      const s = el('span', 'tag-seg');
      s.style.width = `${total > 0 ? (tagged / total) * 100 : 0}%`;
      s.title = `태그 ${pct(tagged, total)}%`;
      tagSeg.push(s);
    }
    stack.replaceChildren(...tagSeg, ...majors.map((m, i) => {
      const s = el('span', `c${Math.min(i + 1, 5)}`);
      s.style.width = `${total > 0 ? (m.amount / total) * 100 : 0}%`;
      s.title = `${m.major} ${pct(m.amount, total)}%`;
      return s;
    }));

    legend.replaceChildren(...majors.map((m, i) => {
      const share = el('div', 'share');
      const row = el('button', 'row');
      row.type = 'button';
      row.setAttribute('aria-expanded', String(open.has(m.major)));
      const name = el('span', 'name');
      name.append(el('span', null, m.major), ' ', el('span', 'sub', m.groups.filter((g) => g.minor && !off.has(g.key) && untagged(g) > 0).map((g) => g.minor).join(' · ')));
      row.append(el('span', `dot c${Math.min(i + 1, 5)}`), name, el('span', 'amount', won(m.amount)), el('span', 'pct', `${pct(m.amount, total)}%`));
      row.addEventListener('click', () => {
        if (open.has(m.major)) open.delete(m.major); else open.add(m.major);
        renderLegend();
      });
      share.append(row);

      if (open.has(m.major)) {
        const minors = el('div', 'minors');
        m.groups.forEach((g) => {
          const on = !off.has(g.key);
          const line = el('div', on ? 'minor' : 'minor off');
          const track = el('span', 'track');
          const fill = el('span', 'fill');
          fill.style.width = `${on ? pct(untagged(g), m.amount) : 0}%`;
          track.append(fill);
          line.append(
            el('span', 'mname', g.minor || '소분류 없음'),
            track,
            el('span', 'mamount', won(untagged(g))),
            el('span', 'mpct', on ? `${pct(untagged(g), m.amount)}%` : '뺌'),
            switchButton(g.key, on, label(g)),
          );
          minors.append(line);
        });
        share.append(minors);
      }
      return share;
    }));
  }

  /**
   * 태그 줄: 결제 줄의 data-tags · data-krw (취소 · 환산 전은 data-krw 가 없다) 로 태그마다 합계 · 건수를 다시 낸다.
   * 뺀 분류의 결제는 빠진다. 다 빠진 태그는 숨기고, 태그 줄이나 분류 줄이 없으면 "태그 미포함" 구분선도 숨긴다
   */
  function renderTags() {
    const box = document.getElementById('tag-legend');
    if (!box) return;
    const total = sum(included(current));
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
    let hash = location.hash;
    try { hash = decodeURIComponent(hash); } catch (e) { /* 그대로 */ }
    const rows = [...byTag.entries()]
      .sort((a, b) => b[1].amount - a[1].amount || a[0].localeCompare(b[0]))
      .map(([tag, t]) => {
        const row = el('a', hash === `#t-${tag}` ? 'row picked' : 'row');
        row.href = `#t-${encodeURIComponent(tag)}`;
        row.dataset.tag = tag;
        const ratio = total > 0 ? Math.min(1, Math.max(0, t.amount / total)) : 0;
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

  /**
   * 뺀 분류 목록 (대분류가 통째로 빠지면 위 목록에서 사라지므로 여기서 다시 넣는다).
   * 많아지면 지저분해서 처음엔 접어 두고 제목을 누르면 편다
   */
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
    // 서버는 최근 달부터 그린다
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

  /** 달력 칸 합계도 뺀 분류를 빼고 다시 낸다 (결제 줄의 data-krw: 취소 · 환산 전은 없다) */
  function renderCalendar() {
    const totals = new Map();
    document.querySelectorAll('.ledger-day .item[data-krw]').forEach((item) => {
      if (off.has(item.dataset.statsKey)) return;
      const date = item.closest('.ledger-day').dataset.date;
      totals.set(date, (totals.get(date) || 0) + Number(item.dataset.krw));
    });
    document.querySelectorAll('#ledger-cal .cal-day[data-date]').forEach((cell) => {
      const v = totals.get(cell.dataset.date) || 0;
      cell.querySelector('.spent').textContent = v > 0 ? cellAmount(v) : '';
      cell.classList.toggle('has', v > 0);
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

  render();
})();

/** 달력 칸에 쓸 금액: "21,000", 100만 원부터는 "123만" (LedgerCalendar.cellAmount 와 같다) */
function cellAmount(won) {
  return won >= 1000000 ? `${Math.floor(won / 10000).toLocaleString('ko-KR')}만` : Math.round(won).toLocaleString('ko-KR');
}

/*
 * 결제 내역 거르기: 달력 칸을 누르면 그 날 결제만 (주소는 #d-2026-11-29), 태그별 줄을 누르면 그 태그 결제만 (#t-공주여행) 남긴다.
 * 같은 것을 다시 누르거나 "모두 보기" 를 누르면 다시 전부 보인다. 뒤로 가기로도 돌아간다
 */
(() => {
  const cal = document.getElementById('ledger-cal');
  const payments = document.getElementById('payments');
  if (!cal || !payments) return;
  const tags = document.getElementById('tag-legend');
  const title = document.getElementById('payments-title');
  const all = document.getElementById('payments-all');
  const more = payments.querySelector('details.more');
  let moreOpen = more ? more.open : false;

  function hash() {
    try {
      return decodeURIComponent(location.hash);
    } catch (e) {
      return location.hash;
    }
  }

  function pickedDate() {
    const m = /^#d-(\d{4}-\d{2}-\d{2})$/.exec(hash());
    return m && cal.querySelector(`.cal-day[data-date="${m[1]}"]`) ? m[1] : null;
  }

  function pickedTag() {
    const m = /^#t-(\S+)$/.exec(hash());
    return m && tags && [...tags.querySelectorAll('.row[data-tag]')].some((r) => r.dataset.tag === m[1]) ? m[1] : null;
  }

  const hasTag = (item, tag) => (item.dataset.tags || '').split(' ').includes(tag);

  function show(scroll) {
    const date = pickedDate();
    const tag = date ? null : pickedTag();
    const filtered = !!(date || tag);
    cal.querySelectorAll('.cal-day').forEach((c) => c.classList.toggle('picked', !!date && c.dataset.date === date));
    if (tags) tags.querySelectorAll('.row[data-tag]').forEach((r) => r.classList.toggle('picked', r.dataset.tag === tag));
    payments.classList.toggle('filtered', filtered);
    payments.querySelectorAll('.ledger-day').forEach((d) => {
      let visible = 0;
      d.querySelectorAll('.item').forEach((item) => {
        item.hidden = !!tag && !hasTag(item, tag);
        if (!item.hidden) visible++;
      });
      d.hidden = (!!date && d.dataset.date !== date) || visible === 0;
    });
    // 고른 결제가 "더 보기" 안에 있을 수 있어서 고른 동안은 펴 두고, 풀면 원래대로
    if (more) more.open = filtered ? true : moreOpen;
    all.hidden = !filtered;
    const day = date && payments.querySelector(`.ledger-day[data-date="${date}"] .day`);
    title.textContent = day ? `${day.textContent} 결제` : tag ? `🔖 ${tag} 결제` : '결제 내역';
    if (filtered && scroll && payments.getBoundingClientRect().top > window.innerHeight * 0.6) {
      payments.scrollIntoView({ behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth', block: 'start' });
    }
  }

  function go(next) {
    history.pushState(null, '', next || location.pathname + location.search);
    show(true);
  }

  cal.addEventListener('click', (e) => {
    const cell = e.target.closest('.cal-day[data-date]');
    if (!cell) return;
    e.preventDefault();
    go(pickedDate() === cell.dataset.date ? null : `#d-${cell.dataset.date}`);
  });
  if (tags) {
    tags.addEventListener('click', (e) => {
      const row = e.target.closest('.row[data-tag]');
      if (!row) return;
      e.preventDefault();
      go(pickedTag() === row.dataset.tag ? null : `#t-${encodeURIComponent(row.dataset.tag)}`);
    });
  }
  all.addEventListener('click', () => go(null));
  if (more) more.addEventListener('toggle', () => { if (!pickedDate() && !pickedTag()) moreOpen = more.open; });
  window.addEventListener('popstate', () => show(false));
  show(false);
})();
