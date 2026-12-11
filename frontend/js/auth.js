// NOTE FRONTEND: Điều khiển form đăng nhập; api.js thực hiện yêu cầu và backend quyết định danh tính/quyền.
// Luồng chung: sự kiện người dùng → kiểm tra dữ liệu/trạng thái → gọi API hoặc dựng giao diện → cập nhật kết quả.
const loginForm = document.getElementById('login-form');
let loginSubmitting = false, loginChecking = true, loginRedirecting = false, loginCheckVersion = 0;
// NOTE FRONTEND: Chỉ nhận URL next cùng origin và thuộc danh sách trang cho phép để quay lại sau đăng nhập.
function loginDestination(user) {
    const fallback = {admin:'bookings.html',receptionist:'operations.html'}[user?.role]||'landing.html';
    return loginNext(user)||fallback;
}
function loginNext(user) {
    const next=new URLSearchParams(window.location.search).get('next');
    if(!next)return '';
    try {
        const url=new URL(next,window.location.href);
        if(url.origin!==window.location.origin || url.username || url.password)return '';
        if(url.pathname==='/pages/landing.html' && !url.search && !url.hash)return '';
        const accessible=['landing','explore','reserve','account','assistant','policies','support','guest-bookings','guest-services','documents'];
        if(user?.role==='admin')accessible.push('bookings','operations','payments','customers','services','checkin','checkout','rooms','statistics','rag-documents');
        if(user?.role==='receptionist'){
            if(['/pages/guest-bookings.html','/pages/guest-services.html','/pages/documents.html'].includes(url.pathname))return '';
            accessible.push('operations');
        }
        if(accessible.some(page=>url.pathname==='/pages/'+page+'.html'))return url.pathname+url.search+url.hash;
    } catch (_) {}
    return '';
}
function authPageUrl(path) {
    const next=loginNext({role:'admin'});
    const url=new URL(path,window.location.href);
    if(next)url.searchParams.set('next',next);
    return url.pathname+url.search;
}
// NOTE FRONTEND: Hiện thông báo đăng nhập bằng textContent, chọn vai trò alert/status cho trình đọc màn hình.
function loginMessage(message = '', type = 'error') {
    const alert = document.getElementById('alert-message');
    if (!alert) return;
    alertMessageVersion++;
    alert.textContent = message; alert.className = 'alert alert-' + type;
    alert.style.display = message ? 'block' : 'none';
    alert.setAttribute('role', type === 'error' ? 'alert' : 'status');
}
// NOTE FRONTEND: Đánh dấu trường không hợp lệ và gắn thông báo ngay cạnh ô nhập.
function loginFieldError(id, message = '') {
    document.getElementById(id).setAttribute('aria-invalid', String(!!message));
    const error = document.getElementById(id + '-error');
    error.textContent = message; error.hidden = !message;
}
// NOTE FRONTEND: Khóa ô/nút khi đang kiểm tra phiên, gửi mật khẩu hoặc chuyển trang; hiển thị đúng trạng thái hiện tại.
function updateLoginControls() {
    if (!loginForm) return;
    const locked = loginSubmitting || loginChecking || loginRedirecting;
    ['username', 'password', 'password-toggle'].forEach(id => { document.getElementById(id).disabled = locked; });
    loginForm.querySelector('[type="submit"]').disabled = locked;
    loginForm.setAttribute('aria-busy', String(locked));
    document.getElementById('login-submit-label').textContent = loginChecking ? 'Đang kiểm tra...' : loginSubmitting ? 'Đang đăng nhập...' : loginRedirecting ? 'Đang chuyển trang...' : 'Đăng nhập';
    document.getElementById('login-status').textContent = loginChecking ? 'Đang kiểm tra phiên đăng nhập...' : loginSubmitting ? 'Đang xác nhận tài khoản...' : loginRedirecting ? 'Đăng nhập thành công. Đang chuyển trang...' : '';
}
// NOTE FRONTEND: Kiểm tra phiên sẵn có, bỏ kết quả cũ nếu đã có lần kiểm tra mới; đăng nhập rồi thì chuyển đến trang đích.
async function initializeLoginSession(force = false) {
    if (!loginForm) return;
    const version = ++loginCheckVersion;
    loginChecking = true; updateLoginControls();
    const user = await checkLogin(force);
    if (version !== loginCheckVersion) return;
    loginChecking = false;
    if (user) { loginRedirecting = true; updateLoginControls(); window.location.replace(loginDestination(user)); }
    else updateLoginControls();
}
if (loginForm) {
    bindPasswordVisibility(document.getElementById('password'), document.getElementById('password-toggle'));
    for (const id of ['username', 'password']) {
        document.getElementById(id).addEventListener('input', () => { loginFieldError(id); loginMessage(); });
    }
    // NOTE FRONTEND: Chặn gửi form mặc định và gửi lặp, kiểm tra độ dài rồi POST thông tin đăng nhập.
    // Sau thành công, dùng vai trò do máy chủ trả về để chọn trang đích.
    loginForm.addEventListener('submit', async event => {
        event.preventDefault(); if (loginSubmitting || loginChecking || loginRedirecting) return;
        const username = document.getElementById('username').value.trim();
        const password = document.getElementById('password').value;
        loginFieldError('username', !username || username.length > 50 ? 'Nhập tên đăng nhập, tối đa 50 ký tự.' : '');
        loginFieldError('password', !password || password.length > 256 ? 'Nhập mật khẩu, tối đa 256 ký tự.' : '');
        if (!username || username.length > 50 || !password || password.length > 256) {
            document.getElementById(!username || username.length > 50 ? 'username' : 'password').focus(); return;
        }
        loginMessage(); loginSubmitting = true; updateLoginControls();
        try {
            const {user}=await apiPost('/auth/login', {username, password});
            if(!['admin','customer','receptionist'].includes(user?.role))throw new Error('Không xác nhận được tài khoản. Vui lòng thử lại.');
            document.getElementById('password').value = '';
            setPasswordVisibility(document.getElementById('password'), document.getElementById('password-toggle'));
            loginRedirecting = true; window.location.replace(loginDestination(user));
        } catch (error) {
            setPasswordVisibility(document.getElementById('password'), document.getElementById('password-toggle'));
            loginMessage(error.message || 'Không thể đăng nhập. Vui lòng thử lại!');
        } finally {
            loginSubmitting = false; updateLoginControls();
            if (!loginRedirecting) document.getElementById('password').focus();
        }
    });
}
document.addEventListener('DOMContentLoaded', async () => {
    if (!loginForm) return;
    if(['register','forgot-password','reset-password'].includes(new URLSearchParams(window.location.search).get('view')))return;
    if (new URLSearchParams(window.location.search).get('changed') === '1') loginMessage('Đã đổi mật khẩu. Vui lòng đăng nhập lại!', 'success');
    if (new URLSearchParams(window.location.search).get('registered') === '1') loginMessage('Tài khoản đã được tạo. Hãy đăng nhập để tiếp tục.', 'success');
    await initializeLoginSession();
});
window.addEventListener('pagehide', () => {
    if (!loginForm) return;
    document.getElementById('password').value = '';
    setPasswordVisibility(document.getElementById('password'), document.getElementById('password-toggle'));
});
window.addEventListener('pageshow', event => {
    if (event.persisted && loginForm) { loginRedirecting = false; initializeLoginSession(true); }
});
