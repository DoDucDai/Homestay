// NOTE FRONTEND: Chọn màn hình đăng ký khách hàng, quên mật khẩu hoặc đặt lại mật khẩu theo query view.
// Luồng chung: sự kiện người dùng → kiểm tra dữ liệu/trạng thái → gọi API hoặc dựng giao diện → cập nhật kết quả.
'use strict';
const customerViews={register:'register-view','forgot-password':'forgot-password-view','reset-password':'reset-password-view'};
const requestedCustomerView=new URLSearchParams(window.location.search).get('view');
const selectedCustomerView=Object.hasOwn(customerViews,requestedCustomerView)?customerViews[requestedCustomerView]:'login-view';
for(const id of ['login-view',...Object.values(customerViews)])document.getElementById(id).hidden=id!==selectedCustomerView;
const customerTitles={register:'Đăng ký khách hàng', 'forgot-password':'Quên mật khẩu', 'reset-password':'Đặt lại mật khẩu'};
document.title=(Object.hasOwn(customerTitles,requestedCustomerView)?customerTitles[requestedCustomerView]:'Đăng nhập')+' - Homestay';
document.querySelector('.login-form-panel').setAttribute('aria-labelledby',requestedCustomerView==='register'?'register-title':requestedCustomerView==='forgot-password'?'forgot-password-title':requestedCustomerView==='reset-password'?'reset-password-title':'login-title');
document.body.classList.toggle('customer-register-page',selectedCustomerView==='register-view');
let resetToken=new URLSearchParams((window.location.hash || '').slice(1)).get('token') || '';
if(requestedCustomerView==='reset-password' && window.history)window.history.replaceState(null,'',window.location.pathname+window.location.search);
for(const link of document.querySelectorAll('[data-auth-view-link]'))link.href=authPageUrl(link.getAttribute('href'));

// NOTE FRONTEND: Hiển thị kết quả trả về từ server trong vùng trạng thái của biểu mẫu.
function customerPreviewResult(id,message,isError=false) {
    const target=document.getElementById(id);
    formStatus(target,message,isError);
    target.hidden=!message;
}
for(const id of ['customer-password','customer-confirm','reset-password','reset-confirm'])bindPasswordVisibility(document.getElementById(id),document.getElementById(id+'-toggle'));
// NOTE FRONTEND: Khóa input/nút và đánh dấu aria-busy trong lúc yêu cầu đang gửi để tránh thao tác lặp.
function lockCustomerForm(form,locked) {
    form.setAttribute('aria-busy',String(locked));form.querySelectorAll('input,button').forEach(control=>control.disabled=locked);
}
const registerFeedback = formFeedback('register-errors', {
    'customer-name': contactNameError,
    'customer-phone': contactPhoneError,
    'customer-email': accountEmailError,
    'customer-username': value => !value.trim() ? 'Nhập tên đăng nhập.' : validAccountUsername(value.trim()) ? ''
        : 'Dùng 6–50 ký tự gồm chữ không dấu, số, dấu chấm, gạch dưới hoặc gạch ngang.',
    'customer-password': accountPasswordErrorText,
    'customer-confirm': value => passwordMatchError(value,'customer-password')
}, () => customerPreviewResult('register-status',''));
const recoveryFeedback = formFeedback('forgot-password-errors', {
    'recovery-email': accountEmailError
}, () => customerPreviewResult('recovery-status',''));
const resetFeedback = formFeedback('reset-password-errors', {
    'reset-password': accountPasswordErrorText,
    'reset-confirm': value => passwordMatchError(value,'reset-password')
}, () => customerPreviewResult('reset-status',''));
let registering=false,recovering=false,resetting=false;
// NOTE FRONTEND: Kiểm tra họ tên, liên hệ, username và hai mật khẩu rồi POST /auth/register; quyền customer do backend chọn, không gửi role.
document.getElementById('register-form').addEventListener('submit',async event=>{
    event.preventDefault();if(registering)return;customerPreviewResult('register-status','');
    const value=id=>document.getElementById(id).value;
    const name=value('customer-name').trim(),phone=value('customer-phone').trim(),email=value('customer-email').trim(),username=value('customer-username').trim();
    if (!registerFeedback.check()) return;
    const password=value('customer-password');
    registering=true;lockCustomerForm(event.currentTarget,true);customerPreviewResult('register-status','Đang tạo tài khoản...');
    try {
        await apiPost('/auth/register',{fullName:name,phone,email,username,password});
        for(const id of ['customer-password','customer-confirm'])document.getElementById(id).value='';
        const user=await checkLogin(true);
        customerPreviewResult('register-status','Tài khoản đã được tạo. Đang chuyển trang...');
        window.location.replace(user?loginDestination(user):authPageUrl('login.html?registered=1'));
    } catch(error) { customerPreviewResult('register-status',error.message || 'Chưa xác nhận được đăng ký. Hãy thử đăng nhập trước khi gửi lại.',true);registering=false;lockCustomerForm(document.getElementById('register-form'),false); }
});
async function checkPasswordRecovery() {
    const info=document.getElementById('recovery-info');
    try {
        const capabilities=await readPageJson(API_BASE+'/auth/capabilities',{credentials:'include'});
        if(capabilities.passwordRecoveryAvailable===true) {
            document.getElementById('recovery-availability').hidden=true;
            document.getElementById('forgot-password-form').hidden=false;
            return;
        }
        info.textContent='Dịch vụ gửi email khôi phục mật khẩu chưa được kích hoạt. Vui lòng liên hệ trực tiếp với cơ sở lưu trú để được hỗ trợ.';
    } catch {
        info.textContent='Chưa thể kiểm tra dịch vụ gửi email. Vui lòng thử lại hoặc liên hệ cơ sở lưu trú.';
    }
    document.getElementById('recovery-help').hidden=false;
}
if(requestedCustomerView==='forgot-password')checkPasswordRecovery();

// NOTE FRONTEND: Gửi email đến /auth/forgot-password và hiện thông báo chung của server, không suy email có tài khoản từ thông báo.
document.getElementById('forgot-password-form').addEventListener('submit',async event=>{
    event.preventDefault();if(recovering || event.currentTarget.hidden)return;customerPreviewResult('recovery-status','');
    if (!recoveryFeedback.check()) return;
    const email=document.getElementById('recovery-email').value.trim();
    recovering=true;lockCustomerForm(event.currentTarget,true);
    try { const result=await apiPost('/auth/forgot-password',{email});customerPreviewResult('recovery-status',result.message); }
    catch(error) { customerPreviewResult('recovery-status',error.message || 'Không thể yêu cầu đặt lại mật khẩu.',true); }
    finally { recovering=false;lockCustomerForm(document.getElementById('forgot-password-form'),false); }
});
// NOTE FRONTEND: Gửi token lấy từ liên kết cùng mật khẩu mới đã xác nhận; thành công thì xóa token và chuyển về đăng nhập.
document.getElementById('reset-password-form').addEventListener('submit',async event=>{
    event.preventDefault();if(resetting)return;
    const password=document.getElementById('reset-password').value;
    if(!resetToken){customerPreviewResult('reset-status','Liên kết không hợp lệ. Vui lòng yêu cầu đặt lại mật khẩu lần nữa.',true);return;}
    if (!resetFeedback.check()) return;
    resetting=true;lockCustomerForm(event.currentTarget,true);
    try { await apiPost('/auth/reset-password',{token:resetToken,password});resetToken='';window.location.replace(authPageUrl('login.html?changed=1')); }
    catch(error) { customerPreviewResult('reset-status',error.message || 'Không thể đặt lại mật khẩu.',true);resetting=false;lockCustomerForm(document.getElementById('reset-password-form'),false); }
});
window.addEventListener('pagehide',()=>{
    resetToken='';for(const id of ['customer-password','customer-confirm','reset-password','reset-confirm'])document.getElementById(id).value='';
});
