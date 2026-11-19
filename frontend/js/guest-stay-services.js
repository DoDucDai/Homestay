let guestStayPicker,guestStayBooking,guestStayBusy=false,guestStayAttempt=null,guestStayEpoch=0;
const stayServiceEl=id=>document.getElementById('guest-stay-'+id);
const guestStayId=Number(new URLSearchParams(window.location.search).get('booking'));
function guestStayControls(){
    stayServiceEl('send').disabled=guestStayBusy||(!guestStayAttempt&&(!guestStayBooking||guestStayBooking.status!=='CheckedIn'||!stayServiceEl('ack').checked));
    stayServiceEl('reload').disabled=guestStayBusy||Boolean(guestStayAttempt);stayServiceEl('send').textContent=guestStayAttempt?'Kiểm tra và gửi lại yêu cầu cũ':'Gửi yêu cầu dịch vụ';
    for(const node of document.querySelectorAll('#guest-stay-picker input,#guest-stay-picker button'))node.disabled=guestStayBusy||Boolean(guestStayAttempt);
}
async function loadGuestStayServices(){
    if(guestStayBusy||guestStayAttempt)return;const epoch=++guestStayEpoch;guestStayBusy=true;guestStayControls();
    try{
        if(!Number.isInteger(guestStayId)||guestStayId<1)throw Error('Liên kết đặt phòng chưa hợp lệ.');
        const [booking,result]=await Promise.all([apiGet('/guest/bookings/'+guestStayId),apiGet('/guest/bookings/'+guestStayId+'/service-requests')]);if(epoch!==guestStayEpoch)return;guestStayBooking=booking;
        stayServiceEl('summary').textContent=(booking.reference||'Đặt phòng '+guestStayId)+' · '+booking.roomName+' · '+(serviceBookingLabels[result.bookingStatus]||result.bookingStatus);
        renderServiceRequests(stayServiceEl('requests'),result,false,loadGuestStayServices);
        guestStayPicker=new GuestServicePicker(stayServiceEl('picker'),()=>({roomId:booking.roomId,unit:booking.billingUnit,start:booking.scheduledStartAt,end:booking.scheduledEndAt,guests:result.guests}),()=>{stayServiceEl('ack').checked=false;guestStayControls();});await guestStayPicker.load();
        stayServiceEl('status').textContent=result.bookingStatus==='CheckedIn'?'Chọn dịch vụ để gửi yêu cầu.':'Chỉ gửi bổ sung khi đang ở; dịch vụ trước khi đến được chọn trong báo giá.';
    }catch(error){guestStayBooking=null;stayServiceEl('status').textContent=error.message;}
    finally{guestStayBusy=false;guestStayControls();}
}
async function sendGuestStayService(){
    if(guestStayBusy)return;
    try{if(!guestStayAttempt){if(!stayServiceEl('ack').checked)throw Error('Cần xác nhận điều kiện dịch vụ.');const selected=guestStayPicker.requests();if(selected.length!==1)throw Error('Mỗi lần gửi chọn một dịch vụ; có thể gửi thêm sau khi nhận kết quả.');const choice=selected[0],item=guestStayPicker.rows.get(choice.serviceId).item;guestStayAttempt={key:crypto.randomUUID(),body:{...choice,expectedUnitPrice:item.unitPrice,expectedPolicyRevision:item.policyRevision,accepted:true}};}}
    catch(error){stayServiceEl('status').textContent=error.message;return;}
    guestStayBusy=true;guestStayControls();
    try{await apiPost('/guest/bookings/'+guestStayId+'/service-requests',guestStayAttempt.body,guestStayAttempt.key);guestStayAttempt=null;stayServiceEl('ack').checked=false;guestStayBusy=false;await loadGuestStayServices();}
    catch(error){if(error.status>=400&&error.status<500&&error.status!==408){guestStayAttempt=null;stayServiceEl('ack').checked=false;}stayServiceEl('status').textContent=(error.message||'Chưa nhận được kết quả.')+(guestStayAttempt?' Yêu cầu có thể đã ghi nhận. Bấm gửi lại để kiểm tra cùng yêu cầu.':'');}
    finally{guestStayBusy=false;guestStayControls();}
}
stayServiceEl('reload').addEventListener('click',loadGuestStayServices);stayServiceEl('send').addEventListener('click',sendGuestStayService);stayServiceEl('ack').addEventListener('change',guestStayControls);loadGuestStayServices();
