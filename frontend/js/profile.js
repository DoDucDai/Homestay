// NOTE FRONTEND: Hiển thị và sửa hồ sơ của tài khoản hiện tại; không có trường cho người dùng tự đổi role.
// Luồng chung: sự kiện người dùng → kiểm tra dữ liệu/trạng thái → gọi API hoặc dựng giao diện → cập nhật kết quả.
// NOTE FRONTEND: Đổ họ tên, ảnh chữ viết tắt, ID và quyền vào trang; đồng bộ trạng thái email qua profile-email.js nếu đã được nạp.
function renderAccountProfile(user){
    const role={admin:'Quản trị viên',receptionist:'Lễ tân',customer:'Khách hàng'}[user.role];
    const name=user.fullName?.trim() || user.username;
    document.getElementById('profile-name').textContent=name;
    document.getElementById('profile-avatar').textContent=name.trim().split(/\s+/).slice(-2).map(part=>part[0]).join('').toLocaleUpperCase('vi');
    document.getElementById('profile-role').textContent=role;
    document.getElementById('profile-contact').textContent=user.email || '';
    document.getElementById('profile-username').textContent=user.username;
    document.getElementById('profile-id').textContent='TK'+user.userId;
    document.getElementById('profile-operation-link').href={admin:'bookings.html',receptionist:'operations.html',customer:'guest-bookings.html'}[user.role];
    document.getElementById('profile-operation-label').textContent={admin:'Lịch đặt phòng',receptionist:'Vận hành phòng',customer:'Đặt phòng của tôi'}[user.role];
    if(typeof renderEmailVerification==='function')renderEmailVerification(user);
}
document.addEventListener('DOMContentLoaded',async()=>{
    const user=await checkLogin();if(!user)return;
    renderAccountProfile(user);
    document.getElementById('profile-password-button').addEventListener('click',()=>document.getElementById('account-change-btn').click());

    const form=document.getElementById('profile-edit-form');
    const keys=['fullName','phone','email','birthDate','city'];
    const fill=user=>keys.forEach(key=>{document.getElementById('edit-'+key).value=user[key]||'';});
    document.getElementById('edit-birthDate').max=vietnamToday();
    const status=document.getElementById('profile-edit-status');
    const button=form.querySelector('button');
    fill(user);
    button.disabled=false;
    const feedback = formFeedback('profile-edit-errors', {
        'edit-fullName': contactNameError,
        'edit-phone': contactPhoneError,
        'edit-email': accountEmailError,
        'edit-birthDate': value => {
            if (!value) return 'Chọn ngày sinh.';
            const time = Date.parse(value+'T00:00:00Z');
            if (!Number.isFinite(time) || new Date(time).toISOString().slice(0,10)!==value) return 'Ngày sinh không hợp lệ.';
            return value < '1900-01-01' || value > vietnamToday() ? 'Chọn ngày sinh từ 01/01/1900 đến hôm nay.' : '';
        },
        'edit-city': value => !value.trim() ? 'Nhập thành phố đang ở.' : value.trim().length>100 ? 'Tên thành phố tối đa 100 ký tự.' : ''
    }, () => { status.textContent=''; });
    form.addEventListener('submit',async event=>{
        event.preventDefault();
        if (button.disabled || !feedback.check()) return;
        const body=Object.fromEntries(keys.map(key=>[key,document.getElementById('edit-'+key).value.trim()]));
        button.disabled=true;formStatus(status,'Đang lưu…');
        const inputs=form.querySelectorAll('input');
        for (const input of inputs) input.readOnly=true;
        try {const result=await apiPut('/auth/profile',body);fill(result.user);renderAccountProfile(result.user);addAccountControls(result.user);feedback.reset();status.textContent='';successToast('Đã lưu thông tin tài khoản.');}
        catch(error){formStatus(status,error.message||'Không thể lưu thông tin.',true);}
        finally {button.disabled=false;for (const input of inputs) input.readOnly=false;}
    });
});
window.addEventListener('pageshow',event=>{if(event.persisted)window.location.reload();});
