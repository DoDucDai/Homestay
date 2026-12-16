// NOTE FRONTEND: Trang giới thiệu và phần tài khoản/số liệu theo phiên; thống kê tải từ dữ liệu phòng hiện tại.
// Luồng chung: sự kiện người dùng → kiểm tra dữ liệu/trạng thái → gọi API hoặc dựng giao diện → cập nhật kết quả.
let landingLoading=false,landingReady=false;
// NOTE FRONTEND: Đặt tài khoản đã xác thực hoặc nút đăng nhập lên header, dùng bộ dựng menu chung.
function renderLandingAccount(user) {
    renderPublicAccount(document.getElementById('public-account'),user);
}
async function loadLandingRooms(){
    if(landingLoading)return;landingLoading=true;
    const status=document.getElementById('landing-sync');
    const retry=document.getElementById('landing-retry');
    retry.hidden=true;
    status.textContent='Đang tải thông tin phòng…';
    const slow=setTimeout(()=>{status.textContent='Kết nối đang chậm. Bạn vẫn có thể mở trang đặt phòng.';},4000);
    try{
        const {roomCount, propertyCount, roomTypes} = await readPageJson('/api/public/rooms/summary');
        if (!Number.isInteger(roomCount) || !Number.isInteger(propertyCount) || !Array.isArray(roomTypes)) {
            throw Error('Dữ liệu thống kê phòng chưa hợp lệ.');
        }
        document.getElementById('landing-total').textContent = roomCount;
        document.getElementById('landing-free').textContent = propertyCount;
        document.getElementById('landing-types-count').textContent = roomTypes.length;
        document.getElementById('landing-sync').textContent='Danh mục cập nhật lúc '+vietnamNow().slice(11,16)+'. Chọn lịch để kiểm tra phòng trống.';
        const select=document.getElementById('landing-room-type'), previous=select.value;
        select.replaceChildren(selectOption('', 'Tất cả loại phòng'));
        for (const type of roomTypes) select.append(selectOption(type, type));
        if (roomTypes.includes(previous)) select.value = previous;
        landingReady = true;
    }catch(err){
        document.getElementById('landing-sync').textContent=landingReady?'Chưa đồng bộ · Đang hiển thị lần tải trước':'Chưa kết nối được dữ liệu phòng';
        retry.hidden=false;
    }finally{clearTimeout(slow);landingLoading=false;}
}
document.addEventListener('DOMContentLoaded',async()=>{
    document.getElementById('landing-retry').addEventListener('click',loadLandingRooms);
    loadLandingRooms();
    const user=await checkLogin();
    renderLandingAccount(user);
    if(!user) {
        document.getElementById('landing-greeting').textContent='Chào mừng bạn đến với Homestay';
        document.querySelectorAll('a[href]').forEach(link=>{
            const target=new URL(link.href,window.location.href);
            if(target.origin===window.location.origin && target.pathname.startsWith('/pages/') && !['/pages/landing.html','/pages/explore.html','/pages/reserve.html','/pages/login.html','/pages/policies.html','/pages/assistant.html','/pages/support.html'].includes(target.pathname))
                link.href='login.html?next='+encodeURIComponent(target.pathname+target.search+target.hash);
        });
    } else {
        document.getElementById('landing-greeting').textContent='Chào '+(user.fullName || user.username)+' · Chúc bạn một ngày thật dễ chịu';
    }
    document.getElementById('landing-year').textContent=new Date().getFullYear();
    if(user?.role==='admin'){
        const now=vietnamNow(),nextSlot=new Date(Math.ceil((Date.now()+7*3600000)/900000)*900000).toISOString();
        document.getElementById('landing-date').value=nextSlot.slice(0,10);document.getElementById('landing-date').min=now.slice(0,10);document.getElementById('landing-time').value=nextSlot.slice(11,16);
        document.getElementById('landing-search').addEventListener('submit',event=>{
            event.preventDefault();const date=document.getElementById('landing-date').value,time=document.getElementById('landing-time').value,error=document.getElementById('landing-search-error');
            if(!/^\d{4}-\d{2}-\d{2}$/.test(date) || !/^\d{2}:\d{2}$/.test(time) || date+'T'+time<vietnamNow().slice(0,16)){error.textContent='Chọn ngày và giờ hiện tại hoặc tương lai để xem lịch.';error.hidden=false;return;}
            const params=new URLSearchParams({date,hour:time.slice(0,2),mode:'hours'});const type=document.getElementById('landing-room-type').value;if(type)params.set('type',type);
            window.location.href='bookings.html?'+params;
        });
    }
    window.addEventListener('pageshow',event=>{if(event.persisted)window.location.reload();});
});
