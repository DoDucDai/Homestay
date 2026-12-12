// The demo view uses the existing ledger and simulator. Loading a bookmarked URL is read-only.
const guestPaymentView=new URLSearchParams(window.location.search).get('view')==='payment';
const paymentEl=id=>document.getElementById('guest-payment-'+id);
const demoCheckout={busy:false,booking:null,ledger:null,user:null,id:null,key:null};

function canPayVnpay(ledger,user){
    return user?.role==='customer'&&ledger?.vnpayEnabled===true&&ledger.bookingStatus==='PendingPayment'
        &&Number(ledger.balanceDue)>0&&Number(ledger.credit)===0
        &&!ledger.intents.some(intent=>intent.method!=='VnpaySandbox'||intent.status==='Review');
}

function canCompleteDemoPayment(ledger,user){
    return user?.role==='customer'&&ledger?.simulatorEnabled===true&&ledger.bookingStatus==='PendingPayment'
        &&Number(ledger.balanceDue)>0&&Number(ledger.credit)===0
        &&!ledger.intents.some(intent=>intent.method!=='Simulator'||intent.status==='Review');
}
function isDemoPaymentComplete(ledger){
    return ledger?.simulated===true&&Number(ledger.balanceDue)===0&&Number(ledger.credit)===0
        &&!ledger.intents.some(intent=>intent.status==='Review')
        &&['Confirmed','CheckedIn','CheckedOut'].includes(ledger.bookingStatus);
}
function paymentConfirmationMessage(ledger){
    if(ledger.vnpaySandbox&&isDemoPaymentComplete(ledger))return 'VNPay Sandbox đã ghi nhận giao dịch thử và đơn đã được xác nhận.';
    if(isDemoPaymentComplete(ledger))return 'Hệ thống đã ghi nhận thanh toán giả lập và xác nhận đặt phòng.';
    if(ledger.bookingStatus==='Expired')return 'Giữ chỗ đã hết hạn. Hãy chọn lịch mới để đặt phòng.';
    if(ledger.bookingStatus==='Cancelled')return 'Đặt phòng này đã được hủy.';
    if(ledger.intents.some(intent=>intent.status==='Review'))return 'Khoản thu đang chờ cơ sở đối soát. Xem sổ thanh toán để theo dõi.';
    if(ledger.bookingStatus==='PendingPayment'&&canPayVnpay(ledger,demoCheckout.user)){
        const latest=ledger.intents[0];
        if(latest?.status==='Failed')return 'Giao dịch VNPay Sandbox không thành công. Bạn có thể thử lại trong hạn giữ phòng.';
        if(latest?.status==='Pending')return 'Đang chờ thông báo từ VNPay Sandbox. Tải lại trạng thái sau khi thanh toán.';
        return 'Bạn có thể thanh toán thử qua VNPay Sandbox.';
    }
    if(ledger.bookingStatus==='PendingPayment')return canCompleteDemoPayment(ledger,demoCheckout.user)
        ?'Đặt phòng đang chờ ghi nhận thanh toán demo.'
        :'Đặt phòng đang chờ thanh toán. Mở chi tiết đơn để xem phương thức của bạn.';
    return 'Xem chi tiết đặt phòng để theo dõi trạng thái hiện tại.';
}
function renderDemoCheckout(){
    const {booking,ledger,id,user}=demoCheckout,complete=isDemoPaymentComplete(ledger);
    const payable=canCompleteDemoPayment(ledger,user),payableVnpay=canPayVnpay(ledger,user),showSample=(payable||complete)&&!ledger.vnpaySandbox;
    const reference=booking.reference||'BK'+id;
    paymentEl('content').hidden=false;
    paymentEl('content').classList.toggle('guest-payment-single',!showSample);
    paymentEl('transfer').hidden=!showSample;
    paymentEl('title').textContent=complete?'Đặt phòng thành công':'Thanh toán đặt phòng';
    paymentEl('status').textContent=paymentConfirmationMessage(ledger);
    paymentEl('status').classList.toggle('guest-payment-success',complete);
    paymentEl('amount-label').textContent=complete?'Đã ghi nhận giả lập':'Số tiền mô phỏng';
    paymentEl('amount').textContent=formatMoney(complete?ledger.received:ledger.balanceDue);
    paymentEl('transfer-reference').textContent=reference;
    paymentEl('confirm').hidden=!payable;
    paymentEl('vnpay').hidden=!payableVnpay;
    const rows=[['Mã đặt phòng',reference],['Phòng',booking.roomName],['Cơ sở',booking.propertyName],
        ['Nhận phòng',bookingTime(booking,'checkin')],['Trả phòng',bookingTime(booking,'checkout')],
        ...(ledger.voucherCode?[['Mã '+ledger.voucherCode,'−'+formatMoney(ledger.discountAmount)]]:[]),
        ['Tổng đơn',formatMoney(ledger.total)]];
    const details=paymentEl('details');
    details.replaceChildren(...rows.map(([label,value])=>{
        const row=textNode('div','');
        row.append(textNode('dt',label),textNode('dd',value));
        return row;
    }));
    const receipt=ledger.entries.find(entry=>entry.kind==='Receipt'&&['Simulator','VnpaySandbox'].includes(entry.method)&&!entry.document?.reviewRequired);
    paymentEl('receipt').hidden=!complete||!receipt;
    if(receipt)paymentEl('receipt').href='documents.html?entry='+encodeURIComponent(receipt.entryId);
    paymentEl('recovery').hidden=!['Expired','Cancelled'].includes(ledger.bookingStatus)&&!payableVnpay;
    if(!payable)try{sessionStorage.removeItem(demoCheckout.key);}catch{}
}
function busyDemoCheckout(busy){
    demoCheckout.busy=busy;
    paymentEl('confirm').disabled=busy;
    paymentEl('vnpay').disabled=busy;
    paymentEl('retry').disabled=busy;
}
async function readDemoCheckout(){
    const path='/guest/bookings/'+demoCheckout.id;
    const [booking,ledger]=await Promise.all([apiGet(path),apiGet(path+'/ledger')]);
    demoCheckout.booking=booking;
    demoCheckout.ledger=ledger;
    renderDemoCheckout();
}
async function loadDemoCheckout(continueBooking=false){
    if(demoCheckout.busy)return;
    busyDemoCheckout(true);
    try{
        demoCheckout.user=await checkLogin();
        if(!demoCheckout.user)throw Error('Bạn cần đăng nhập để xem đặt phòng.');
        demoCheckout.key=guestDemoPaymentKey(demoCheckout.user.userId,demoCheckout.id);
        await readDemoCheckout();
    }catch(error){
        paymentEl('status').textContent=error.message||'Chưa tải được đặt phòng.';
        paymentEl('recovery').hidden=false;
        return;
    }finally{busyDemoCheckout(false);}
    let startedHere=false;
    if(continueBooking)try{startedHere=sessionStorage.getItem(demoCheckout.key)==='1';}catch{}
    if(startedHere&&canCompleteDemoPayment(demoCheckout.ledger,demoCheckout.user))await completeDemoCheckout();
}
async function completeDemoCheckout(){
    if(demoCheckout.busy||!canCompleteDemoPayment(demoCheckout.ledger,demoCheckout.user))return;
    busyDemoCheckout(true);
    paymentEl('status').textContent='Đang ghi nhận thanh toán giả lập…';
    const {id,ledger}=demoCheckout;
    try{
        let intent=ledger.intents.find(item=>item.method==='Simulator'&&item.status==='Pending'
            &&Number(item.amount)===Number(ledger.balanceDue));
        if(!intent){
            // Same snapshot produces the same key across retries and concurrent tabs.
            const previous=ledger.intents[0]?.intentId||'new';
            const key='homestay-demo-'+id+'-'+ledger.total+'-'+previous;
            intent=await apiPost('/guest/bookings/'+id+'/payment-intents',
                {method:'Simulator',purpose:'Balance',expectedTotal:ledger.total},key);
        }
        demoCheckout.ledger=await apiPost('/simulator/bookings/'+id+'/intents/'+intent.intentId,{outcome:'Succeeded'});
        renderDemoCheckout();
    }catch(error){
        try{await readDemoCheckout();}catch{}
        if(!isDemoPaymentComplete(demoCheckout.ledger)){
            paymentEl('status').textContent=error.message||'Chưa nhận được kết quả thanh toán demo.';
            paymentEl('recovery').hidden=false;
        }
    }finally{busyDemoCheckout(false);}
}
async function startVnpayCheckout(){
    const {id,ledger,user}=demoCheckout;
    if(demoCheckout.busy||!canPayVnpay(ledger,user))return;
    busyDemoCheckout(true);
    try {
        const key='homestay-vnpay-'+id+'-'+ledger.total+'-'+(ledger.intents[0]?.intentId||'new');
        const response=await apiPost('/guest/bookings/'+id+'/vnpay',{expectedTotal:ledger.total},key);
        const target=new URL(response.url);
        if(target.origin!=='https://sandbox.vnpayment.vn'||target.pathname!=='/paymentv2/vpcpay.html')throw Error('Liên kết VNPay Sandbox không hợp lệ.');
        window.location.assign(target.href);
    } catch(error) {
        paymentEl('status').textContent=error.message;
        paymentEl('recovery').hidden=false;
        busyDemoCheckout(false);
    }
}
if(guestPaymentView){
    document.getElementById('guest-bookings-content').hidden=true;
    paymentEl('view').hidden=false;
    document.title='Thanh toán đặt phòng — Homestay';
    const booking=new URLSearchParams(window.location.search).get('booking');
    if(!/^[1-9]\d{0,9}$/.test(booking||'')||Number(booking)>2147483647){
        paymentEl('status').textContent='Liên kết thanh toán chưa có mã đặt phòng hợp lệ.';
    }else{
        demoCheckout.id=Number(booking);
        paymentEl('booking').href='guest-bookings.html?booking='+booking;
        paymentEl('back').href=paymentEl('booking').href;
        paymentEl('back').textContent='← Chi tiết đặt phòng';
        paymentEl('confirm').addEventListener('click',completeDemoCheckout);
        paymentEl('vnpay').addEventListener('click',startVnpayCheckout);
        paymentEl('retry').addEventListener('click',()=>loadDemoCheckout());
        loadDemoCheckout(true);
    }
}
