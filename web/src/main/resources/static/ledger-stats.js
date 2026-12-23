(() => {
  const root = document.getElementById('ledger-stats');
  if (!root || !root.dataset.stats) return;
  const data = JSON.parse(root.dataset.stats);
  const months = data.months;
  const current = months[months.length - 1];
  const previous = months[months.length - 2];
  if (!current) return;

  const STORE = 'toy.ledger.statsOff';
  const COLORS = 5;
  const off = new Set(load());
  const open = new Set();
  let offOpen = false;

  const won = (n) => `${Math.round(n).toLocaleString('ko-KR')}원`;
  const pct = (part, whole) => (whole > 0 ? Math.round((part / whole) * 100) : 0);
  const width = (part, whole) => `${whole > 0 ? (part / whole) * 100 : 0}%`;
  const color = (i) => `c${Math.min(i + 1, COLORS)}`;
  const label = (g) => (g.minor ? `${g.major} > ${g.minor}` : g.major);
  const isOn = (g) => !off.has(g.key);
  const included = (m) => m.groups.filter(isOn);
  const sum = (groups) => groups.reduce((a, g) => a + g.amount, 0);
  const tagged = (g) => g.tagged || 0;
  const untagged = (g) => g.amount - tagged(g);

  const start = viewState().filter;
  if (start && start.kind === 'cat') open.add(start.value.split('>')[0]);
  render();

  function render() {
    renderHero();
    renderLegend();
    renderTags();
    renderOffList();
    renderMonths();
    renderPayments();
    renderCalendar();
  }

  function toggle(key) {
    if (off.has(key)) off.delete(key); else off.add(key);
    save();
    render();
  }

  function renderHero() {
    const total = sum(included(current));
    const count = current.count - current.groups.filter((g) => !isOn(g)).reduce((a, g) => a + g.count, 0);
    document.getElementById('stat-total').textContent = won(total);

    const sub = document.getElementById('stat-sub');
    sub.replaceChildren(el('span', null, `${count}건 · 하루 평균 ${won(total / data.days)}`));
    const before = previous ? sum(included(previous)) : 0;
    if (before > 0) sub.append(' · 지난달보다 ', comparison(total - before, before));
    if (current.unconverted > 0) {
      sub.append(el('br'), el('span', 'faint', `환산 전 외화 ${current.unconverted}건은 합계에서 빠졌어요`));
    }
  }

  function comparison(diff, before) {
    const p = pct(Math.abs(diff), before);
    if (diff > 0) return el('span', 'bad', `${won(diff)} 더 썼어요 (▲${p}%)`);
    if (diff < 0) return el('span', 'good', `${won(-diff)} 덜 썼어요 (▼${p}%)`);
    return el('span', 'good', '똑같이 썼어요');
  }

  function renderLegend() {
    const legend = document.getElementById('stat-legend');
    const stack = document.getElementById('stat-stack');
    if (!legend || !stack) return;
    document.getElementById('stat-hint').hidden = false;

    const total = sum(included(current));
    const majors = majorShares();
    stack.replaceChildren(...stackSegments(majors, total));
    legend.replaceChildren(...majors.map((m, i) => majorShare(m, i, total)));
  }

  /** 태그 몫을 뺀 대분류별 금액. 큰 것부터 */
  function majorShares() {
    const byMajor = new Map();
    current.groups.forEach((g) => {
      if (!byMajor.has(g.major)) byMajor.set(g.major, []);
      byMajor.get(g.major).push(g);
    });
    return [...byMajor.entries()]
      .map(([major, groups]) => ({
        major,
        groups: groups.sort((a, b) => untagged(b) - untagged(a)),
        amount: groups.filter(isOn).reduce((a, g) => a + untagged(g), 0),
      }))
      .filter((m) => m.amount > 0)
      .sort((a, b) => b.amount - a.amount);
  }

  function stackSegments(majors, total) {
    const tagTotal = included(current).reduce((a, g) => a + tagged(g), 0);
    const tagSegments = tagTotal > 0 ? [segment('tag-seg', '태그', tagTotal, total)] : [];
    return [...tagSegments, ...majors.map((m, i) => segment(color(i), m.major, m.amount, total))];
  }

  function segment(className, name, amount, total) {
    const s = el('span', className);
    s.style.width = width(amount, total);
    s.title = `${name} ${pct(amount, total)}%`;
    return s;
  }

  function majorShare(m, i, total) {
    const share = el('div', 'share');
    share.append(majorRow(m, i, total));
    if (open.has(m.major)) share.append(minorLines(m));
    return share;
  }

  function majorRow(m, i, total) {
    const minors = m.groups.filter((g) => g.minor && isOn(g) && untagged(g) > 0).map((g) => g.minor).join(' · ');
    const name = el('span', 'name');
    name.append(el('span', null, m.major), ' ', el('span', 'sub', minors));

    const row = el('button', 'row');
    row.type = 'button';
    row.setAttribute('aria-expanded', String(open.has(m.major)));
    row.append(el('span', `dot ${color(i)}`), name, el('span', 'amount', won(m.amount)), el('span', 'pct', `${pct(m.amount, total)}%`));
    row.addEventListener('click', () => {
      if (open.has(m.major)) open.delete(m.major); else open.add(m.major);
      renderLegend();
    });
    return row;
  }

  function minorLines(m) {
    const { filter } = viewState();
    const minors = el('div', 'minors');
    minors.append(...m.groups.map((g) => minorLine(g, m.amount, isFilter(filter, 'cat', g.key))));
    return minors;
  }

  function minorLine(g, majorAmount, picked) {
    const on = isOn(g);
    const share = pct(untagged(g), majorAmount);
    const line = el('div', `minor${on ? '' : ' off'}${picked ? ' picked' : ''}`);
    line.dataset.cat = g.key;
    line.tabIndex = 0;
    line.setAttribute('role', 'button');
    line.setAttribute('aria-pressed', String(picked));
    line.append(
      el('span', 'mname', g.minor || '소분류 없음'),
      bar('track', 'fill', `${on ? share : 0}%`),
      el('span', 'mamount', won(untagged(g))),
      el('span', 'mpct', on ? `${share}%` : '뺌'),
      switchButton(g.key, on, label(g)),
    );
    return line;
  }

  function renderTags() {
    const box = document.getElementById('tag-legend');
    if (!box) return;
    const total = sum(included(current));
    const { filter } = viewState();
    const rows = tagTotals().map((t) => tagRow(t, total, isFilter(filter, 'tag', t.tag)));
    box.replaceChildren(...rows);
    box.hidden = rows.length === 0;

    const divider = document.getElementById('tag-divider');
    const legend = document.getElementById('stat-legend');
    if (divider) divider.hidden = rows.length === 0 || !legend || legend.children.length === 0;
  }

  /** 화면의 결제에서 태그마다 더한다. 큰 것부터, 같으면 이름 순 */
  function tagTotals() {
    const byTag = new Map();
    document.querySelectorAll('.ledger-day .item[data-tags][data-krw]').forEach((item) => {
      if (off.has(item.dataset.statsKey)) return;
      new Set(item.dataset.tags.split(' ').filter(Boolean)).forEach((tag) => {
        const t = byTag.get(tag) || { tag, amount: 0, count: 0 };
        t.amount += Number(item.dataset.krw);
        t.count += 1;
        byTag.set(tag, t);
      });
    });
    return [...byTag.values()].sort((a, b) => b.amount - a.amount || a.tag.localeCompare(b.tag));
  }

  function tagRow({ tag, amount, count }, total, picked) {
    const ratio = total > 0 ? Math.min(1, Math.max(0, amount / total)) : 0;
    const name = el('span', 'name');
    name.append(el('span', 'tag-pill', `🔖 ${tag}`), ' ', el('span', 'sub', `${count}건`), bar('tag-track', 'tag-fill', `${ratio * 100}%`));

    const row = el('a', picked ? 'row picked' : 'row');
    row.href = `#t-${encodeURIComponent(tag)}`;
    row.dataset.tag = tag;
    row.append(el('span', 'dot tag-dot'), name, el('span', 'amount', won(amount)), el('span', 'pct', `${Math.round(ratio * 100)}%`));
    return row;
  }

  function renderOffList() {
    const list = document.getElementById('stat-off-list');
    list.hidden = off.size === 0;
    if (off.size === 0) return;
    if (!offOpen) {
      list.replaceChildren(offHead());
      return;
    }
    list.replaceChildren(offHead(), el('div', 'faint', '스위치를 켜면 다시 넣어요'), ...[...off].sort().map(offLine));
  }

  function offHead() {
    const amount = sum(current.groups.filter((g) => !isOn(g)));
    const head = el('button', 'off-head');
    head.type = 'button';
    head.setAttribute('aria-expanded', String(offOpen));
    head.append(el('span', null, `통계에서 뺀 분류 ${off.size}개 · 이 달 ${won(amount)}`), el('span', 'chevron', offOpen ? '접기' : '펼치기'));
    head.addEventListener('click', () => { offOpen = !offOpen; renderOffList(); });
    return head;
  }

  function offLine(key) {
    const [major, minor] = key.split('>');
    const g = current.groups.find((group) => group.key === key) || { major, minor, amount: 0 };
    const line = el('div', 'minor off');
    line.append(el('span', 'mname', label(g)), el('span', 'mamount', won(g.amount)), switchButton(key, false, label(g)));
    return line;
  }

  /** 막대는 이번 달이 맨 위라 months 와 순서가 거꾸로다 */
  function renderMonths() {
    const totals = months.map((m) => sum(included(m))).reverse();
    const max = Math.max(1, ...totals);
    document.querySelectorAll('#stat-months .bar-row').forEach((row, i) => {
      const total = totals[i];
      if (total == null) return;
      row.querySelector('.fill').style.width = `${Math.min(100, Math.max(0, (total / max) * 100))}%`;
      row.querySelector('.value').textContent = won(total);
    });
    document.getElementById('stat-months-note').hidden = off.size === 0;
  }

  function renderPayments() {
    document.querySelectorAll('.item[data-stats-key]').forEach((item) => {
      item.classList.toggle('stats-off', off.has(item.dataset.statsKey));
    });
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

  function bar(trackClass, fillClass, fillWidth) {
    const track = el('span', trackClass);
    const fill = el('span', fillClass);
    fill.style.width = fillWidth;
    track.append(fill);
    return track;
  }

  function el(tag, className, text) {
    const e = document.createElement(tag);
    if (className) e.className = className;
    if (text != null) e.textContent = text;
    return e;
  }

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
})();
