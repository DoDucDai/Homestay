const changeLabels={Change:'Đổi lịch / phòng',Cancel:'Hủy đặt phòng',Requested:'Chờ cơ sở phản hồi',Quoted:'Chờ bạn chấp thuận',Accepted:'Đã áp dụng',Withdrawn:'Đã rút yêu cầu',Rejected:'Không được chấp thuận'};
function workField(form,label,name,type='text',value=''){const wrap=textNode('label',label),input=document.createElement(type==='textarea'?'textarea':'input');if(type!=='textarea')input.type=type;input.name=name;input.value=value;wrap.append(input);form.append(wrap);return input;}
function changeRequestStatus(request){
    if(request.kind!=='Cancel')return changeLabels[request.status];
    return ({Requested:'Đã gửi yêu cầu',Quoted:'Đã gửi yêu cầu · Chờ chấp thuận điều kiện hủy',Accepted:'Đã chấp thuận hủy'})[request.status]||changeLabels[request.status];
}
class BookingChangeView {
    constructor(root,booking,operations=false){this.root=root;this.booking=booking;this.id=booking.bookingId;this.operations=operations;this.path=(operations?'/bookings/':'/guest/bookings/')+this.id;this.busy=false;this.attempt=null;}
    async load(){if(this.busy)return;this.root.replaceChildren(textNode('p','Đang tải yêu cầu…'));try{this.requests=(await apiGet(this.path+'/change-requests')).requests;this.render();}catch(e){this.root.replaceChildren(textNode('p',e.message),actionButton('Thử lại','btn btn-secondary',()=>this.load()));}}
    async run(action){if(this.busy)return;this.busy=true;this.root.querySelectorAll('input,button,select,textarea').forEach(e=>e.disabled=true);try{await action();this.busy=false;await this.load();this.root.dispatchEvent(new CustomEvent('booking-updated',{bubbles:true,detail:{booking:this.id}}));}catch(e){this.busy=false;this.render();this.message.textContent=e.message;}}
    render(){this.root.replaceChildren(textNode('h2',this.operations?'Yêu cầu của khách':'Đổi, hủy và gia hạn'));this.message=textNode('p','','work-status');this.message.setAttribute('role','status');this.root.append(this.message);
        for(const request of this.requests){const item=textNode('article','','work-item');item.append(textNode('h3',changeLabels[request.kind]),textNode('p',changeRequestStatus(request)),textNode('p',request.reason));const p=request.proposal;
            if(p){if(request.kind==='Cancel'){item.append(textNode('p','Đã thu ròng '+formatMoney(p.netReceived)+' · '+(request.status==='Accepted'?'Phí đã chốt ':'Phí đề xuất ')+formatMoney(p.fee)+' · Khoản hoàn '+formatMoney(p.refundAmount)),textNode('p',p.reason),textNode('p',p.notice));}else{item.append(textNode('p',p.room.roomCode+' — '+p.room.roomName),textNode('p',stayTimeLabel(p.selection.scheduledStartAt)+' đến '+stayTimeLabel(p.selection.scheduledEndAt)+' · '+p.guests+' khách'),textNode('p','Tổng mới: '+formatMoney(p.grandTotal)+' · Chênh lệch: '+formatMoney(p.grandTotal-p.previousTotal)));if(p.voucherCode)item.append(textNode('p','Mã '+p.voucherCode+' giảm '+formatMoney(p.discountAmount)+' trên giá phòng mới.'));}if(request.expiresAt)item.append(textNode('p','Đề xuất có hạn đến '+stayTimeLabel(request.expiresAt)));}
            if(!this.operations&&request.status==='Quoted'){const form=document.createElement('form');form.className='work-form';const label=textNode('label','Tôi đã đọc và đồng ý lịch, số tiền và điều kiện mới.');const accepted=document.createElement('input');accepted.type='checkbox';accepted.required=true;label.prepend(accepted);form.append(label);const button=textNode('button','Chấp thuận đề xuất','btn btn-primary');button.type='submit';form.append(button);form.addEventListener('submit',async e=>{
                e.preventDefault();
                if (request.kind==='Cancel') {
                    const code=this.booking.reference || 'BK'+this.id;
                    const message='Đơn '+code+' có phí hủy '+formatMoney(p.fee)+'. Khoản hoàn dự kiến là '+formatMoney(p.refundAmount)+'.';
                    if (!await askConfirmation(message,'Xác nhận hủy đặt phòng?')) return;
                }
                this.run(()=>apiPost(this.path+'/change-requests/'+request.requestId+'/accept',{expectedRevision:request.revision,accepted:true}));
            });item.append(form);}
            if(!this.operations&&['Requested','Quoted'].includes(request.status))item.append(actionButton('Rút yêu cầu này','btn btn-secondary',()=>this.run(()=>apiPost(this.path+'/change-requests/'+request.requestId+'/withdraw',{}))));
            if(this.operations&&request.kind==='Cancel'&&['Requested','Quoted'].includes(request.status)){const form=document.createElement('form');form.className='work-form';const fee=workField(form,'Phí hủy đề xuất (VNĐ)','fee','number',p?.fee??0);fee.min=0;fee.step=1;fee.required=true;const reason=workField(form,'Điều kiện và căn cứ thỏa thuận','reason','textarea',p?.reason||'');reason.required=true;reason.maxLength=500;const button=textNode('button','Gửi điều kiện để khách chấp thuận','btn btn-primary');button.type='submit';form.append(button);form.addEventListener('submit',e=>{e.preventDefault();this.run(()=>apiPost(this.path+'/change-requests/'+request.requestId+'/proposal',{expectedRevision:request.revision,fee:validMoney(fee.value,'Phí hủy'),reason:reason.value}));});item.append(form);}this.root.append(item);
        }
        if(this.operations)return;
        if(this.attempt){this.root.append(textNode('p','Yêu cầu trước chưa nhận được kết quả. Gửi lại cùng mã để kiểm tra.'),actionButton('Kiểm tra yêu cầu đã gửi','btn btn-secondary',()=>this.submit()));return;}
        if(this.booking.status==='Confirmed'&&!this.requests.some(r=>['Requested','Quoted'].includes(r.status))){const details=document.createElement('details');details.append(textNode('summary','Yêu cầu đổi lịch, phòng hoặc số khách'));const form=document.createElement('form');form.className='work-form';const room=document.createElement('select');room.name='room';room.required=true;
            const roomLabel=textNode('label','Phòng khả dụng theo lịch mới');roomLabel.append(room);const guests=workField(form,'Số khách','guests','number',this.booking.guests||1);guests.min=1;guests.max=20;guests.required=true;
            const hourly=this.booking.billingUnit==='Hour',start=workField(form,hourly?'Giờ nhận mới (giờ Việt Nam)':'Ngày nhận mới','start',hourly?'datetime-local':'date',(hourly?this.booking.scheduledStartAt:this.booking.checkinDate)?.slice(0,hourly?16:10)||''),end=workField(form,hourly?'Giờ trả mới (giờ Việt Nam)':'Ngày trả mới','end',hourly?'datetime-local':'date',(hourly?this.booking.scheduledEndAt:this.booking.checkoutDate)?.slice(0,hourly?16:10)||'');start.required=end.required=true;
            let generation=0;
            const feedback=textNode('p','');feedback.setAttribute('role','status');
            const fetchRooms=async()=>{
                const attempt=++generation;room.replaceChildren();feedback.textContent='Đang kiểm tra lịch…';
                const query=new URLSearchParams({billingUnit:this.booking.billingUnit,guests:guests.value,limit:'100',
                    ...(hourly?{checkinAt:start.value+'+07:00',checkoutAt:end.value+'+07:00'}:{checkinDate:start.value,checkoutDate:end.value})});
                try{
                    let offset=0,found=0,more;
                    do{
                        query.set('offset',offset);
                        const result=await apiGet(this.path+'/room-options?'+query);
                        if(attempt!==generation)return;
                        for(const value of result.rooms){
                            const option=selectOption(value.roomId,value.propertyName+' · '+value.roomCode+' — '+value.roomName+' · '+formatMoney(value.estimatedRoomTotal));
                            room.append(option);if(value.roomId===this.booking.roomId)room.value=value.roomId;
                        }
                        found+=result.rooms.length;offset+=result.rooms.length;more=result.hasMore&&result.rooms.length>0;
                    }while(more);
                    feedback.textContent=found?'Giá phòng dự kiến cho toàn bộ lịch vừa chọn.':'Không còn phòng phù hợp.';
                }catch(error){if(attempt===generation)feedback.textContent=error.message;}
            };
            for(const input of [guests,start,end])input.addEventListener('input',()=>{generation++;room.replaceChildren();feedback.textContent='Hãy kiểm tra lại phòng theo lịch mới.';});
            form.append(actionButton('Tìm phòng theo lịch mới','btn btn-secondary',fetchRooms),roomLabel,feedback);
            details.addEventListener('toggle',()=>{if(details.open&&!room.options.length)fetchRooms();});
            const reason=workField(form,'Lý do đổi','reason','textarea');reason.required=true;reason.maxLength=500;const button=textNode('button','Lấy báo giá đổi lịch','btn btn-primary');button.type='submit';form.append(button);form.addEventListener('submit',e=>{e.preventDefault();const selection={roomId:Number(room.value),guests:Number(guests.value),billingUnit:this.booking.billingUnit,...(hourly?{checkinAt:start.value+'+07:00',checkoutAt:end.value+'+07:00'}:{checkinDate:start.value,checkoutDate:end.value})};this.attempt={key:crypto.randomUUID(),body:{kind:'Change',reason:reason.value,selection}};this.submit();});details.append(form);this.root.append(details);
            const cancel=document.createElement('form');cancel.className='work-form';const why=workField(cancel,'Lý do muốn hủy','cancelReason','textarea');why.required=true;why.maxLength=500;const cb=textNode('button','Gửi yêu cầu hủy','btn btn-secondary');cb.type='submit';cancel.append(cb,textNode('p','Đặt phòng vẫn có hiệu lực trong khi chờ cơ sở đề xuất điều kiện và bạn đồng ý.'));cancel.addEventListener('submit',e=>{e.preventDefault();this.attempt={key:crypto.randomUUID(),body:{kind:'Cancel',reason:why.value}};this.submit();});this.root.append(cancel);
        }
        if(['Confirmed','CheckedIn'].includes(this.booking.status))this.extension();
    }
    submit(){return this.run(async()=>{try{await apiPost(this.path+'/change-requests',this.attempt.body,this.attempt.key);this.attempt=null;}catch(e){if(e.status>=400&&e.status<500&&e.status!==408)this.attempt=null;throw e;}});}
    extension(){const details=document.createElement('details');details.className='guest-stay-extension';details.append(textNode('summary','Gia hạn giờ / thêm đêm'));const form=document.createElement('form');form.className='work-form';const end=workField(form,'Giờ trả mới (giờ Việt Nam)','extendEnd','datetime-local',this.booking.scheduledEndAt?.slice(0,16)||'');end.required=true;const get=textNode('button','Xem giá gia hạn','btn btn-secondary');get.type='submit';form.append(get);const result=textNode('div','');let quote=null;end.addEventListener('input',()=>{quote=null;result.replaceChildren();});form.addEventListener('submit',async e=>{e.preventDefault();if(this.busy)return;get.disabled=true;result.textContent='Đang kiểm tra lịch và giá…';try{const requested=end.value;const next=await apiGet(this.path+'/extension-preview?checkoutAt='+encodeURIComponent(requested+'+07:00'));if(end.value!==requested)return;quote=next;result.replaceChildren(textNode('p','Thêm '+formatMoney(quote.extraAmount)+' để ở đến '+stayTimeLabel(quote.scheduledEndAt)));const accept=actionButton('Tôi đồng ý giá và xác nhận gia hạn','btn btn-primary',()=>this.run(()=>apiPost(this.path+'/extend',{checkoutAt:requested+'+07:00',expectedStayRevision:quote.stayRevision,expectedAmount:quote.extraAmount,accepted:true})));result.append(accept);}catch(error){result.textContent=error.message;}finally{get.disabled=false;}});details.append(form,result);this.root.append(details);}
}
