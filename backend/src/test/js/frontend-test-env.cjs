// NOTE KIỂM THỬ: Môi trường DOM/API giả dùng chung cho kiểm thử JavaScript: tạo phần tử, sự kiện, ngữ cảnh VM và ghi lại yêu cầu.
// Code chạy bằng Node trong môi trường giả để kiểm tra frontend; các assert so kết quả thực tế với kết quả mong đợi.
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');
const assert = require('node:assert/strict');
const root = path.resolve(__dirname, '../../../../frontend/js');
const payload = `O'Neil <img src=x onerror="globalThis.pwned=1"><script>globalThis.pwned=1</script>`;
class Element {
    constructor(tag = 'div') { this.tagName = tag.toUpperCase(); this.children = []; this.style = {}; this.dataset = {}; this.events = {}; this.attributes = {}; this.value = ''; this._text = ''; this.className = ''; this.disabled = false; this.selectedIndex = 0; this.classList = { add() {}, remove() {} }; }
    set textContent(value) { this._text = String(value); this.children = []; }
    get textContent() { return this._text + this.children.map(child => child.textContent).join(''); }
    set innerHTML(value) { throw new Error('Unsafe innerHTML reached: ' + value); }
    get firstElementChild() { return this.children[0]; }
    get options() { return this.children; }
    appendChild(child) { child.parentNode=this;this.children.push(child); return child; }
    remove() { if(this.parentNode) this.parentNode.children=this.parentNode.children.filter(n=>n!==this); }
    focus() { this.focused=true; }
    append(...children) { children.forEach(child => this.appendChild(child)); }
    replaceChildren(...children) { this._text = ''; this.children = []; this.append(...children); }
    addEventListener(type, fn) { this.events[type] = fn; }
    querySelector(selector) {
        if (selector === 'input[type="radio"]:checked') {
            return this.querySelectorAll('input').find(input => input.type === 'radio' && input.checked) || null;
        }
        const matches=node=>selector.startsWith('.') ? node.className.split(/\s+/).includes(selector.slice(1)) : node.tagName===selector.toUpperCase();
        for(const child of this.children) { if(matches(child))return child;const nested=child.querySelector(selector);if(nested)return nested; }
        return null;
    }
    querySelectorAll(selector) {
        const selectors=selector.split(',').map(value=>value.trim());
        const matches=node=>selectors.some(value=>value.startsWith('.') ? node.className.split(/\s+/).includes(value.slice(1)) : node.tagName===value.toUpperCase());
        return this.children.flatMap(child=>[...(matches(child)?[child]:[]),...child.querySelectorAll(selector)]);
    }
    getAttribute(name) { return name === 'data-price' ? this.dataset.price : this.attributes[name] ?? null; }
    setAttribute(name, value) { this.attributes[name] = value; }
    removeAttribute(name) { delete this.attributes[name]; }
}
function env(module, options = {}) {
    const elements = new Map(), events = {}, writes = [], confirmations = [];
    const el = id => { if (!elements.has(id)) elements.set(id, new Element(id.includes('tbody') ? 'tbody' : 'div')); return elements.get(id); };
    const session=new Map();
    const context = vm.createContext({
        crypto:require("node:crypto").webcrypto,
        Node: Element, document: { body:new Element('body'),createElementNS:(_,tag)=>new Element(tag),createElement: tag => new Element(tag), getElementById: el,
            addEventListener: (name, fn) => { events[name] = fn; }, querySelectorAll: selector => selector.startsWith('#invoice-details') ? [...elements].filter(([id]) => id.startsWith('inv-')).map(([, node]) => node) : [], querySelector: () => null },
        window: { location: { pathname: '/pages/rooms.html', replace() {} }, addEventListener() {} },
        sessionStorage: {getItem:key=>session.get(key)??null,setItem:(key,value)=>session.set(key,String(value)),removeItem:key=>session.delete(key)}, setTimeout: () => 0, clearTimeout() {}, setInterval: () => 0, URLSearchParams,
        fetch: async () => ({ ok: true, status: 200, json: async () => ({ success: true, user: { role: 'admin' } }) }),
        confirm: message => { confirmations.push(message); return false; }, console
    });
    vm.runInContext(fs.readFileSync(path.join(root, 'api.js'), 'utf8'), context);
    vm.runInContext(fs.readFileSync(path.join(root, 'form-feedback.js'), 'utf8'), context);
    if(module==='rooms'||module==='explore')vm.runInContext(fs.readFileSync(path.join(root,'room-photos.js'),'utf8'),context);
    if(module === 'rooms') vm.runInContext(fs.readFileSync(path.join(root, 'room-stay.js'), 'utf8'), context);
    vm.runInContext(fs.readFileSync(path.join(root, module + '.js'), 'utf8'), context);
    if (!options.realConfirmation) context.askConfirmation = async message => context.confirm(message);
    // Rendering protected admin actions requires a verified identity in the fixture.
    vm.runInContext("currentUser = {userId:1,role:'admin'}", context);
    context.apiGet = async () => [];
    context.apiPost = async (endpoint, body) => { writes.push({ endpoint, body }); return { success: true }; };
    context.apiPut = context.apiPost;
    context.apiDelete = async endpoint => { writes.push({endpoint}); return {success:true}; };
    context.confirm = () => true;
    context.window.print = () => { context.printCount = (context.printCount || 0) + 1; };
    return { context, el, elements, events, writes, confirmations };
}

module.exports = {env, Element, payload, root};
