const serviceRequestLabels={Requested:'Chờ cơ sở xác nhận',Accepted:'Đã nhận yêu cầu · Chưa cung cấp',Fulfilled:'Đã cung cấp',Rejected:'Cơ sở từ chối',Cancelled:'Đã hủy yêu cầu',Voided:'Đã điều chỉnh bỏ khoản thu'};
const serviceBookingLabels={PendingPayment:'Chờ thanh toán',Confirmed:'Đã xác nhận',CheckedIn:'Đang lưu trú',CheckedOut:'Đã hoàn tất',Expired:'Hết hạn giữ chỗ',Cancelled:'Đã hủy'};
function renderServiceRequests(target,result,admin,reload){
    target.replaceChildren();
    if(!result.requests.length){target.append(textNode('p','Chưa có yêu cầu dịch vụ.'));return;}
    for(const request of result.requests){
        const line=request.line,card=textNode('article','','service-request-card');
        card.id='service-request-'+request.requestId;
        card.append(textNode('h3',line.label+' · '+serviceRequestLabels[request.status]),textNode('p',line.quantity+' '+line.unitLabel+' × '+formatMoney(line.unitPrice)+' = '+formatMoney(line.total)),textNode('p','Dùng lúc '+stayTimeLabel(line.serviceAt)));
        if(request.events?.length){const history=document.createElement('details');history.append(textNode('summary','Lịch sử yêu cầu'));for(const event of request.events)history.append(textNode('p',(serviceRequestLabels[event.status]||event.status)+' · '+event.reason));card.append(history);}
        let choices=[];
        if(request.status==='Requested')choices=admin?['Accepted','Rejected','Cancelled']:['Cancelled'];
        if(request.status==='Accepted')choices=admin?['Fulfilled','Cancelled']:['Cancelled'];
        if(request.status==='Fulfilled'&&admin)choices=['Voided'];
        if(choices.length){const reason=document.createElement('textarea');reason.maxLength=500;reason.rows=2;reason.setAttribute('aria-label','Lý do xử lý '+line.label);reason.placeholder='Nhập lý do xử lý yêu cầu';card.append(reason);const actions=textNode('div','','service-request-actions'),status=textNode('p','');
            for(const next of choices){const button=actionButton(({Accepted:'Nhận yêu cầu',Rejected:'Từ chối',Cancelled:'Hủy yêu cầu',Fulfilled:'Xác nhận đã cung cấp',Voided:'Điều chỉnh bỏ khoản thu'})[next],'btn btn-secondary',async()=>{
                if(!reason.value.trim()){status.textContent='Nhập lý do để lưu lịch sử.';reason.focus();return;}
                for(const node of actions.children)node.disabled=true;reason.disabled=true;
                const endpoint=admin?'/bookings/'+result.bookingId+'/service-requests/'+request.requestId+'/status':'/guest/bookings/'+result.bookingId+'/service-requests/'+request.requestId+'/cancel';
                try{await apiPost(endpoint,{status:next,expectedRevision:request.revision,reason:reason.value.trim()});await reload();}
                catch(error){status.textContent=error.message||'Chưa xác định kết quả. Tải lại yêu cầu trước khi thử tiếp.';for(const node of actions.children)node.disabled=false;reason.disabled=false;}
            });actions.append(button);}card.append(actions,status);
        }target.append(card);
    }
}
