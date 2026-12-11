/* Shared by the dedicated assistant page and the floating quick chat. */
window.HomestayChat = {
 bookingHref({roomId, filters = {}, alternative = false, watch = false, checkin, checkout} = {}) {
  const query = new URLSearchParams();
  const unit = filters.billingUnit || (checkin || checkout ? 'Night' : '');
  const allowed = ['guests', 'minTotal', 'maxTotal', 'propertyId', 'includeSuggestions', 'type', 'q', 'roomCode', 'amenities'];
  for (const key of allowed) if (filters[key]) query.set(key, filters[key]);
  if (roomId) query.set('room', String(roomId));
  if (unit) query.set('billingUnit', unit);
  if (unit === 'Hour') {
   const now = filters.startMode === 'Now';
   for (const key of now ? ['startMode', 'durationMinutes'] : ['checkinAt', 'checkoutAt']) {
    if (filters[key]) query.set(key, filters[key]);
   }
   if (now ? filters.durationMinutes : filters.checkinAt && filters.checkoutAt) query.set('search', '1');
  }
  if (unit === 'Night') {
   const start = filters.checkinDate || checkin, end = filters.checkoutDate || checkout;
   if (start) query.set('checkinDate', start);
   if (end) query.set('checkoutDate', end);
   if (start && end && start < end) query.set('search', '1');
  }
  if (alternative) query.set('from', 'alternative');
  if (watch && query.has('search')) query.set('watch', '1');
  return 'reserve.html' + (query.size ? '?' + query : '');
 },
 mount(host, {compact = false, onChange = () => {}, onBusy = () => {}, onDatesChange = () => {}} = {}) {
  const el = (tag, value, className) => {
   const node = document.createElement(tag);
   if (value) node.textContent = value;
   if (className) node.className = className;
   return node;
  };
  let busy = false, disposed = false, messages = [];
  let dateHint = '', useFilledFilters = false;
  const fields = {};
  const selection = () => {
   const filters = {};
   const unit = fields.billingUnit.value;
   const now = fields.startMode.checked;
   const keys = ['billingUnit', 'guests', 'maxTotal', 'roomCode', ...(unit === 'Hour' ? (now ? ['durationMinutes'] : ['checkinAt', 'checkoutAt']) : ['checkinDate', 'checkoutDate'])];
   for (const key of keys) if (fields[key].value.trim()) {
    filters[key] = fields[key].type === 'datetime-local' ? fields[key].value + '+07:00' : fields[key].value.trim();
   }
   if (unit === 'Hour' && now) filters.startMode = 'Now';
   if (unit === 'Hour' && dateHint && !filters.checkinAt) filters.checkinDate = dateHint;
   if (fields.includeSuggestions.checked) filters.includeSuggestions = 'true';
   return filters;
  };
  const snapshot = () => ({messages: messages.map(message => ({...message})), filters: selection(),
   checkin: fields.checkinDate.value, checkout: fields.checkoutDate.value});
  const log = el('div', '', 'ai-thread');
  log.setAttribute('role', 'log');
  log.setAttribute('aria-live', 'polite');
  log.setAttribute('aria-label', 'Cuộc trò chuyện với Mochi');
  const dates = el('div', '', 'ai-dates');
  const groups = {night: [], hour: [], scheduled: [], duration: []};
  function field(key, title, type, group) {
   const label = el('label', title);
   const input = el(type === 'select' ? 'select' : 'input');
   if (type !== 'select') input.type = type;
   label.append(input);
   dates.append(label);
   if (group) groups[group].push(label);
   fields[key] = input;
   return input;
  }
  const mode = field('billingUnit', 'Hình thức lưu trú', 'select');
  for (const [value, label] of [['', 'Theo câu hỏi'], ['Night', 'Qua đêm'], ['Hour', 'Theo giờ']]) {
   const option = el('option', label);
   option.value = value;
   mode.append(option);
  }
  const guests = field('guests', 'Số khách', 'number');
  guests.min = '1'; guests.max = '20';
  const budget = field('maxTotal', 'Ngân sách cả kỳ (đ)', 'number');
  budget.min = '0'; budget.max = '999999999999';
  field('roomCode', 'Mã phòng nếu có', 'text').maxLength = 50;
  field('includeSuggestions', 'Xem phòng có sức chứa gợi ý', 'checkbox');
  const today = new Date(Date.now() + 7 * 3600000).toISOString().slice(0, 10);
  for (const [key, label] of [['checkinDate', 'Ngày nhận'], ['checkoutDate', 'Ngày trả']]) {
   field(key, label, 'date', 'night').min = today;
  }
  field('startMode', 'Nhận ngay', 'checkbox', 'hour');
  field('checkinAt', 'Giờ nhận (giờ VN)', 'datetime-local', 'scheduled');
  field('checkoutAt', 'Giờ trả (giờ VN)', 'datetime-local', 'scheduled');
  const duration = field('durationMinutes', 'Số phút ở', 'number', 'duration');
  duration.min = '1'; duration.max = '10080';

  const form = el('form', '', 'ai-composer');
  const input = el('textarea');
  input.required = true;
  input.maxLength = 1800;
  input.placeholder = 'Ví dụ mai 14h–17h, 2 người, dưới 400k';
  input.setAttribute('aria-label', 'Tin nhắn cho Mochi');
  input.rows = compact ? 2 : 1;
  const send = el('button', 'Gửi ↗', 'ai-send');
  send.type = 'submit';
  form.append(input, send);
  function resizeInput() {
   if (!input.clientWidth) return;
   input.style.height = 'auto';
   input.style.height = input.scrollHeight + 'px';
  }
  input.addEventListener('input', resizeInput);
  const inputObserver = new ResizeObserver(resizeInput);
  inputObserver.observe(form);
  const status = el('p', '', 'ai-chat-status');
  status.setAttribute('role', 'status');
  const suggestions = el('div', '', 'ai-prompts');
  for (const question of ['Tìm phòng trống cho tôi', 'Đặt phòng như thế nào?', 'Khi nào cần thanh toán giữ chỗ?']) {
   const button = el('button', question);
   button.type = 'button';
   button.onclick = () => { input.value = question; resizeInput(); input.focus(); };
   suggestions.append(button);
  }
  function append(role, text) {
   const row = el('article', '', 'ai-message ai-message-' + role);
   row.append(el('small', role === 'user' ? 'Bạn' : 'Mochi'), el('p', text));
   log.append(row);
   log.scrollTop = log.scrollHeight;
   return row;
  }
  const knownLinks = new Set(['/pages/policies.html#dieu-khoan', '/pages/reserve.html', '/pages/support.html', '/pages/guest-bookings.html']);
  function addSources(row, sources) {
   if (!Array.isArray(sources) || !sources.length) return;
   const details = el('details');
   details.append(el('summary', 'Nguồn tham khảo'));
   for (const source of sources) {
    const label = source.title + ' · ' + source.version;
    if (knownLinks.has(source.href)) {
     const link = el('a', label);
     link.href = source.href;
     details.append(link);
    } else details.append(el('p', label));
   }
   row.append(details);
  }
  const welcome = append('assistant', 'Bạn muốn ở theo giờ hay qua đêm? Hãy gửi lịch, số khách và ngân sách, hoặc hỏi Mochi cách đặt phòng.');
  if (!compact) {
   welcome.classList.add('ai-welcome');
   const portrait = el('img');
   portrait.src = '/ai/mascot.svg'; portrait.alt = ''; portrait.width = 90; portrait.height = 106;
   welcome.prepend(portrait, el('h2', 'Mochi tìm phòng theo lịch của bạn'));
  }
  const dateControl = el('details', '', compact ? 'ai-quick-dates' : 'ai-stay-picker');
  const dateSummary = el('summary', 'Lịch ở và bộ lọc');
  const search = el('button', 'Tra phòng theo bộ lọc', 'btn btn-secondary ai-filter-search');
  search.type = 'button';
  search.onclick = () => ask('Tìm phòng theo bộ lọc', false, true);
  dateControl.append(dateSummary, dates, search);
  const handoff = el('a', 'Đặt phòng trực tiếp', 'ai-booking-link');
  function updateDates() {
   const hour = fields.billingUnit.value === 'Hour';
   const now = fields.startMode.checked;
   const name = hour ? 'Theo giờ' : fields.billingUnit.value === 'Night' ? 'Qua đêm' : '';
   dateSummary.textContent = 'Lịch ở và bộ lọc' + (name ? ' · ' + name : '');
   for (const [group, hidden] of [['night', hour], ['hour', !hour], ['scheduled', !hour || now], ['duration', !hour || !now]]) {
    for (const node of groups[group]) node.hidden = hidden;
   }
   handoff.href = HomestayChat.bookingHref({filters: selection()});
   onDatesChange(handoff.href);
  }
  function setSelection(filters, applyOnNextMessage = false) {
   useFilledFilters = applyOnNextMessage;
   dateHint = filters.billingUnit === 'Hour' ? filters.checkinDate || '' : '';
   for (const key of Object.keys(fields)) {
    const field = fields[key];
    if (key === 'startMode') field.checked = filters[key] === 'Now';
    else if (key === 'includeSuggestions') field.checked = filters[key] === 'true';
    else field.value = field.type === 'datetime-local' ? (filters[key] || '').slice(0, 16) : filters[key] || '';
   }
   updateDates();
  }
  dates.addEventListener('change', () => { useFilledFilters = true; updateDates(); });
  host.append(dateControl, log, suggestions, form, status);
  if (compact) host.append(handoff);
  updateDates();
  resizeInput();

  function timeLabel(value) {
   const time = Date.parse(value);
   if (!Number.isFinite(time)) return '';
   return new Intl.DateTimeFormat('vi-VN', {timeZone: 'Asia/Ho_Chi_Minh', dateStyle: 'short', timeStyle: 'short'}).format(time);
  }
  function addRoom(row, room, filters, alternative = false) {
   const card = el('div', '', 'ai-room');
   const estimate = room.estimatedRoomTotal;
   const start = timeLabel(room.selection?.scheduledStartAt), end = timeLabel(room.selection?.scheduledEndAt);
   card.append(el('strong', [room.roomCode, room.roomName].filter(Boolean).join(' · ')));
   if (room.propertyName) card.append(el('p', room.propertyName));
   if (start && end) card.append(el('p', start + ' → ' + end + ' (giờ VN)'));
   if (Number.isFinite(estimate)) card.append(el('p', estimate.toLocaleString('vi-VN') + ' ₫ cả kỳ · Chưa gồm dịch vụ'));
   if (room.availability?.capacityConfirmed === false) {
    card.append(el('p', 'Sức chứa và tiện nghi cần cơ sở xác nhận.', 'ai-room-note'));
   }
   const choose = el('a', 'Chọn phòng này ↗');
   choose.href = HomestayChat.bookingHref({roomId: room.roomId, filters, alternative});
   card.append(choose);
   row.append(card);
  }
  function addActions(row, links, filters) {
   for (const action of links || []) {
    if (!knownLinks.has(action.href)) continue;
    const link = el('a', action.label, 'ai-response-link');
    link.href = action.href === '/pages/reserve.html' ? HomestayChat.bookingHref({filters}) : action.href;
    row.append(link);
   }
  }
  async function ask(message, clearComposer = false, structuredSearch = false) {
   if (!message || busy) return;
   const filters = structuredSearch || useFilledFilters ? selection() : {};
   busy = true;
   onBusy(true);
   const controls = [send, search, ...suggestions.querySelectorAll('button'), ...Object.values(fields)];
   controls.forEach(control => { control.disabled = true; });
   status.textContent = 'Đang kiểm tra thông tin…';
   host.classList.add('is-conversation');
   dateControl.open = false;
   append('user', message);
   if (clearComposer) input.value = '';
   resizeInput();
   messages.push({role: 'user', text: message});
   onChange(snapshot());
   try {
    const signal = AbortSignal.timeout(23000);
    const csrfResponse = await fetch('/api/auth/csrf', {credentials: 'same-origin', cache: 'no-store', signal});
    if (!csrfResponse.ok) throw new Error('Chưa kết nối được Homestay. Vui lòng thử lại.');
    const csrf = await csrfResponse.json();
    const response = await fetch('/api/assistant/public-chat', {method: 'POST', credentials: 'same-origin',
     headers: {'Content-Type': 'application/json', 'X-CSRF-TOKEN': csrf.token}, body: JSON.stringify({message, filters}), signal});
    const data = await response.json();
    if (!response.ok || data.success !== true) throw new Error(data.message || 'Chưa nhận được phản hồi.');
    if (disposed) return;
    const row = append('assistant', data.answer);
    addSources(row, data.sources);
    if (data.filters) setSelection(data.filters, Boolean(data.needsFilters));
    if (data.needsFilters) dateControl.open = true;
    for (const room of data.rooms || []) addRoom(row, room, data.filters || filters);
    for (const option of data.alternatives || []) addRoom(row, option.room, option.filters, true);
    if (data.canWatch) {
     const watch = el('a', 'Báo tôi khi có phòng', 'ai-response-link');
     watch.href = HomestayChat.bookingHref({filters: data.filters || filters, watch: true});
     row.append(watch);
    }
    addActions(row, data.links, data.filters || filters);
    messages.push({role: 'assistant', text: data.answer, sources: data.sources || [], links: data.links || []});
    onChange(snapshot());
    const checkedAt = timeLabel(data.checkedAt);
    status.textContent = checkedAt ? 'Đã tra lúc ' + checkedAt + ' (giờ VN). Kết quả chưa giữ chỗ.' : '';
    log.scrollTop = log.scrollHeight;
   } catch (error) {
    if (!disposed) {
     const link = el('a', 'Mở trang đặt phòng');
     link.href = HomestayChat.bookingHref({filters});
     const label = error.name === 'TimeoutError' ? 'Homestay phản hồi quá lâu.' : error instanceof SyntaxError ? 'Chưa kết nối được Homestay.' : error.message;
     status.replaceChildren(el('span', label + ' '), link);
    }
   } finally {
    busy = false;
    onBusy(false);
    controls.forEach(control => { control.disabled = false; });
   }
  }
  form.addEventListener('submit', event => { event.preventDefault(); ask(input.value.trim(), true); });
  input.addEventListener('keydown', event => {
   if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
    event.preventDefault(); ask(input.value.trim(), true);
   }
  });
  return {
   newChat() {
    if (busy) return false;
    messages = [];
    host.classList.remove('is-conversation');
    log.replaceChildren(welcome);
    status.textContent = '';
    input.value = '';
    resizeInput();
    setSelection({});
    return true;
   },
   restore(saved) {
    if (busy) return false;
    messages = saved.messages.map(message => ({...message}));
    log.replaceChildren();
    host.classList.toggle('is-conversation', messages.length > 0);
    const filters = saved.filters || {checkinDate: saved.checkin || '', checkoutDate: saved.checkout || ''};
    for (const message of messages) {
     const row = append(message.role, message.text);
     addSources(row, message.sources);
     addActions(row, message.links, filters);
    }
    setSelection(filters, true);
    dateControl.open = false;
    input.value = '';
    resizeInput();
    status.textContent = 'Đang xem lịch sử. Hãy tra lại để kiểm tra phòng và giá hiện tại.';
    log.scrollTop = log.scrollHeight;
    return true;
   },
   focus() { input.focus(); },
   dispose() { disposed = true; inputObserver.disconnect(); }
  };
 }
};
