// NOTE FRONTEND: Trạng thái xác thực gắn với email đã lưu trên server; không coi nội dung ô email đang gõ là email đã xác thực.
// Luồng chung: sự kiện người dùng → kiểm tra dữ liệu/trạng thái → gọi API hoặc dựng giao diện → cập nhật kết quả.
'use strict';
let verificationUser=null,verificationBusy=false,verificationNextSend=0,verificationTimer=null;
// Khách có thể quay lại trang đặt phòng hoặc lịch sử của mình sau khi xác thực.
function emailReturnTarget() {
    try {
        const requested=new URLSearchParams(window.location.search).get('next');
        if(!requested)return 'guest-bookings.html';
        const url=new URL(requested,window.location.href);
        if(url.origin===window.location.origin && !url.username && !url.password && ['/pages/reserve.html','/pages/explore.html','/pages/guest-bookings.html'].includes(url.pathname))return url.pathname+url.search+url.hash;
    } catch(_) {}
    return 'guest-bookings.html';
}
// NOTE FRONTEND: Hiện email/trạng thái thực và ẩn thao tác OTP nếu cấu hình đang tắt hoặc email đã xác thực.
function renderEmailVerification(user) {
    verificationUser=user;
    const enabled=user.emailVerificationEnabled!==false;
    const available=emailVerificationAvailable();
    document.getElementById('verification-email').textContent=user.email || 'Chưa có email';
    let description='Xác thực email đã lưu để bảo vệ tài khoản và khôi phục mật khẩu. Nếu đổi email, bạn cần xác thực lại địa chỉ mới.';
    if(!enabled)description='Xác thực email đang tạm tắt. Bạn vẫn có thể sử dụng các chức năng của tài khoản.';
    else if(!available)description='Dịch vụ gửi mã xác thực chưa sẵn sàng. Bạn vẫn có thể sử dụng các chức năng của tài khoản.';
    document.getElementById('verification-description').textContent=description;
    const state=document.getElementById('verification-state');
    state.textContent=user.emailVerified?'Đã xác thực':'Chưa xác thực';
    state.setAttribute('data-verified',String(Boolean(user.emailVerified)));
    document.getElementById('verification-form').hidden=!available || !!user.emailVerified;
    document.getElementById('verification-send').hidden=!available || !!user.emailVerified;
    const back=document.getElementById('verification-return');back.hidden=user.role!=='customer';back.href=emailReturnTarget();
    updateVerificationControls();
}
function emailVerificationAvailable() {
    return !!verificationUser && verificationUser.emailVerificationEnabled!==false && verificationUser.emailVerificationAvailable!==false;
}
// NOTE FRONTEND: Cập nhật nút gửi/xác nhận theo trạng thái bận, cấu hình và thời gian phải chờ trước khi gửi lại.
function updateVerificationControls() {
    const wait=Math.max(0,Math.ceil((verificationNextSend-Date.now())/1000));
    const enabled=emailVerificationAvailable();
    const send=document.getElementById('verification-send');send.disabled=verificationBusy || !enabled || !!wait;
    send.textContent=wait?'Gửi lại sau '+wait+' giây':'Gửi mã xác thực';
    document.getElementById('verification-confirm').disabled=verificationBusy || !enabled;
    if(!wait && verificationTimer){clearInterval(verificationTimer);verificationTimer=null;}
}
document.addEventListener('DOMContentLoaded',()=>{
    const status=document.getElementById('verification-status');
    const feedback = formFeedback('verification-errors', {
        'verification-code': value => /^\d{6}$/.test(value.trim()) ? '' : 'Nhập mã gồm đúng 6 chữ số.'
    });
    document.getElementById('verification-send').addEventListener('click',async()=>{
        if(verificationBusy || !emailVerificationAvailable())return;
        verificationBusy=true;updateVerificationControls();formStatus(status,'Đang gửi mã…');
        try {
            const result=await apiPost('/auth/email-verification/request',{});status.textContent=result.message;
            verificationNextSend=Date.now()+result.retryAfter*1000;
            if(!verificationTimer)verificationTimer=setInterval(updateVerificationControls,1000);
            feedback.reset();
            document.getElementById('verification-code').value='';
            document.getElementById('verification-code').focus();
        } catch(error) { formStatus(status,error.message,true); }
        finally { verificationBusy=false;updateVerificationControls(); }
    });
    document.getElementById('verification-form').addEventListener('submit',async event=>{
        event.preventDefault();if(verificationBusy || !emailVerificationAvailable())return;
        const code=document.getElementById('verification-code').value.trim();
        if(!feedback.check())return;
        verificationBusy=true;updateVerificationControls();formStatus(status,'Đang xác thực…');
        try {
            const result=await apiPost('/auth/email-verification/confirm',{code});
            const user=await checkLogin(true);if(user)renderEmailVerification(user);
            status.textContent=result.message;feedback.reset();document.getElementById('verification-code').value='';
        } catch(error) { formStatus(status,error.message,true); }
        finally { verificationBusy=false;updateVerificationControls(); }
    });
});
