async function showStayOperations(booking){
    const root=document.getElementById('operations-stay');root.hidden=false;
    root.replaceChildren(textNode('h2','Xử lý lưu trú · BK'+booking.bookingId),textNode('p','Ngoại lệ miễn phụ phí: giữ nguyên giá, số khách và giờ trả đã chốt. Cần trao đổi với khách trước khi xác nhận.'));
    const status=textNode('p','','work-status');status.setAttribute('role','status');root.append(status);
    if(['Confirmed','CheckedIn'].includes(booking.status)){
        const move=booking.status==='CheckedIn',form=document.createElement('form');form.className='work-form';
        form.append(textNode('h3',move?'Chuyển khách sang phòng khác':'Ghi nhận nhận phòng sớm'));
        let target,guests;
        if(move){const wrap=textNode('label','Phòng đích đã kiểm tra');target=document.createElement('select');target.required=true;target.append(selectOption('','Chọn phòng'));
            try{
                const candidates=await apiGet('/bookings/'+booking.bookingId+'/move-options');
                if(!status.isConnected)return;
                for(const room of candidates)target.append(selectOption(room.roomId,room.roomCode+' — '+room.roomName));
            }catch(error){status.textContent=error.message;return;}
            wrap.append(target);form.append(wrap,textNode('p','Nếu chưa thấy phòng, kiểm tra trạng thái dọn phòng của các phòng cùng cơ sở. Server sẽ kiểm tra cả lịch tiếp theo.'));
            guests=workField(form,'Số khách đã xác nhận','guests','number');guests.min=1;guests.max=20;guests.required=true;
        }
        const reason=workField(form,'Lý do và nội dung đã trao đổi với khách','reason','textarea');reason.required=true;reason.maxLength=500;
        const consent=textNode('label','Khách đã đồng ý thao tác này, giữ nguyên giá và giờ trả đã chốt.');const accepted=document.createElement('input');accepted.type='checkbox';accepted.required=true;consent.prepend(accepted);form.append(consent);
        const button=textNode('button',move?'Xác nhận chuyển phòng':'Xác nhận nhận sớm','btn btn-primary');button.type='submit';form.append(button);
        let busy=false;form.addEventListener('submit',async e=>{e.preventDefault();if(busy)return;busy=true;button.disabled=true;status.textContent='Đang kiểm tra lịch phòng…';try{await apiPost('/bookings/'+booking.bookingId+'/stay-exception',{kind:move?'RoomMove':'EarlyCheckin',expectedStayRevision:booking.stayRevision,reason:reason.value,accepted:true,...(move?{targetRoomId:Number(target.value),guests:Number(guests.value)}:{})});form.remove();status.textContent='Đã ghi nhận. Lịch sử và trạng thái phòng đã được cập nhật.';await loadOperations();await history();}catch(error){status.textContent=error.message;busy=false;button.disabled=false;}});root.append(form);
    }
    const historyRoot=textNode('div','');root.append(historyRoot);
    async function history(){try{const result=await apiGet('/bookings/'+booking.bookingId+'/stay-events');historyRoot.replaceChildren(textNode('h3','Lịch sử ngoại lệ'));if(!result.events.length)historyRoot.append(textNode('p','Chưa có ngoại lệ.'));for(const event of result.events){const item=textNode('article','','work-item'),saved=JSON.parse(event.snapshot);item.append(textNode('h4',event.kind==='RoomMove'?'Chuyển phòng':'Nhận phòng sớm'),textNode('p',event.reason),textNode('p',stayTimeLabel(saved.effectiveAt)+' · Người ghi nhận: '+event.actorUserId));if(event.kind==='RoomMove')item.append(textNode('p','Phòng #'+saved.previousRoomId+' → #'+saved.roomId));historyRoot.append(item);}}catch(error){status.textContent=error.message;}}
    await history();root.scrollIntoView({block:'start'});
}
