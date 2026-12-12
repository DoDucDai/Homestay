const StayInbox=(()=>{
    const {node,box,input,select,feedback,button,section,required,link,date,image}=StayTools;
    const desk='/desk/plus/messages';
    const labels={Open:'Chờ phản hồi',Accepted:'Đã xác nhận',Rejected:'Đã từ chối',Closed:'Đã đóng',Working:'Đang xử lý',Resolved:'Đã khắc phục'};
    function rebook(b){
        const params=new URLSearchParams({room:b.roomId,billingUnit:b.billingUnit||'Night',guests:b.guests||1,from:'rebook'});
        return 'reserve.html?'+params;
    }
    function calendar(b,origin,now=new Date()){
        const stamp=value=>new Date(value).toISOString().replace(/[-:]/g,'').replace(/\.\d{3}/,'');
        const escape=s=>String(s||'').replace(/\\/g,'\\\\').replace(/\r\n?|\n/g,'\\n').replace(/[,;]/g,'\\$&');
        const encoder=new TextEncoder();
        function fold(line){
            let result='',length=0;
            for(const c of line){
                const n=encoder.encode(c).length;
                if(length+n>75){result+='\r\n ';length=1;}
                result+=c;length+=n;
            }
            return result;
        }
        return ['BEGIN:VCALENDAR','VERSION:2.0','PRODID:-//Homestay//Stay//VI','BEGIN:VEVENT',
            'UID:booking-'+b.bookingId+'@'+new URL(origin).hostname,'DTSTAMP:'+stamp(now),
            'DTSTART:'+stamp(b.scheduledStartAt),'DTEND:'+stamp(b.scheduledEndAt),
            'SUMMARY:'+escape([b.propertyName,b.roomName].join(' · ')),'LOCATION:'+escape(b.propertyAddress),
            'URL:'+origin+'/pages/guest-bookings.html?booking='+b.bookingId,'END:VEVENT','END:VCALENDAR',''].map(fold).join('\r\n');
    }
    function guest(root,b){
        if(b.status==='CheckedOut'){
            root.append(box('stay-tools',link('Đặt lại phòng này',rebook(b)),node('p','Chọn lịch mới để xem phòng trống và giá hiện tại. Bạn chỉ tạo đơn khi xác nhận.')));
        }
        if(b.status==='Confirmed'&&b.scheduledStartAt&&b.scheduledEndAt){
            const error=feedback();
            root.append(box('stay-tools',button('Thêm vào lịch cá nhân',()=>{
                const url=URL.createObjectURL(new Blob([calendar(b,location.origin)],{type:'text/calendar;charset=utf-8'}));
                const a=link('',url);a.download='Homestay-'+b.bookingId+'.ics';document.body.append(a);a.click();a.remove();
                setTimeout(()=>URL.revokeObjectURL(url),1500);
            },error),node('p','Tải lịch một lần theo giờ Việt Nam. Nếu đổi hoặc hủy đơn, hãy cập nhật lịch cá nhân.'),error));
        }
        if(!['Confirmed','CheckedIn','CheckedOut','Cancelled','NoShow'].includes(b.status))return;
        const endpoint='/guest/plus/stays/'+b.bookingId+'/messages';
        root.append(section('Yêu cầu đặc biệt và sự cố',async(body,reload)=>{
            const messages=await apiGet(endpoint);
            if(['Confirmed','CheckedIn'].includes(b.status))composer(body,reload,endpoint,null,b.status==='CheckedIn');
            feed(body,messages,reload,false);
        }));
    }
    function composer(body,reload,endpoint,rooms,canReport){
        const error=feedback(),form=box('tools-grid'),wrap=box('tools-body',form);
        const options=[['Towels','Thêm khăn'],['Pillow','Thêm gối'],['Custom','Yêu cầu khác']];
        if(!canReport)options.push(['Late','Báo đến muộn']);
        if(canReport)options.push(['Issue','Báo sự cố']);
        const room=rooms?select(form,'Phòng gặp sự cố',rooms.map(r=>[r.id,r.site+' · '+r.code])):null;
        const kind=rooms?null:select(form,'Bạn cần hỗ trợ gì?',options);
        const note=input(wrap,rooms?'Mô tả sự cố':'Ghi chú hoặc mô tả','textarea');
        const file=input(wrap,'Ảnh sự cố nếu có · tối đa 5 MB','file');
        function update(){
            file.parentElement.hidden=!!kind&&kind.value!=='Issue';
            note.placeholder=kind?.value==='Late'?'Ví dụ, tôi dự kiến đến lúc 21h':'Nhập nội dung cần hỗ trợ';
        }
        kind?.addEventListener('change',update);update();
        const token=crypto.randomUUID();
        const send=button(rooms?'Ghi nhận sự cố':'Gửi đến lễ tân',async()=>{
            const issue=rooms||kind.value==='Issue';
            const value=note.value.trim();
            if(!value&&(issue||['Custom','Late'].includes(kind.value)))required(note,'nội dung');
            const prefix=kind&&!['Issue','Custom'].includes(kind.value)?kind.selectedOptions[0].textContent:'';
            const text=[prefix,value].filter(Boolean).join(' · ');
            if(text.length>500)throw Error('Hãy rút gọn nội dung còn 500 ký tự.');
            const photo=issue&&file.files[0]?await prepareRoomPhoto(file.files[0]):null;
            const data=rooms?{roomId:Number(required(room,'phòng')),body:text}:{kind:issue?'Issue':'Request',body:text};
            const result=await apiPost(endpoint,data,token);
            if(photo){
                try{await apiPost((rooms?desk:'/guest/plus/issues')+'/'+result.id+'/photo',photo);}
                catch(e){throw Error('Đã ghi nhận sự cố. Ảnh chưa gửi được. Giữ nguyên nội dung để thử lại. '+e.message);}
            }
            await reload();successToast('Đã ghi nhận.');
        },error,true);
        if(!rooms)wrap.append(node('p','Yêu cầu không thay đổi giờ nhận phòng. Dịch vụ tính phí cần được xác nhận riêng.'));
        wrap.append(error,box('tools-row',send));body.append(wrap);
    }
    function feed(body,messages,reload,staff,admin=false){
        const status=feedback();
        body.append(box('tools-row',node('h3',messages.length+' phản ánh và yêu cầu'),button('Làm mới',reload,status)),status);
        if(!messages.length)return;
        messages.sort((a,b)=>Number(['Open','Working'].includes(b.state))-Number(['Open','Working'].includes(a.state)));
        const log=box('tools-log');
        for(const m of messages){
            const issue=m.kind==='Issue';
            const card=node('article','','tools-item'),error=feedback();
            card.append(box('tools-row',node('strong',[m.code,m.bookingId?'BK'+m.bookingId:'',issue?'Sự cố':'Yêu cầu'].filter(Boolean).join(' · ')),
                node('span',labels[m.state],'tools-badge')),node('p',date(m.createdAt)),node('strong',m.body));
            if(m.reply)card.append(node('p','Lễ tân · '+m.reply));
            if(staff&&m.note)card.append(node('p','Nội bộ · '+m.note));
            if(staff&&m.hasPhoto)card.append(image(API_BASE+desk+'/'+m.id+'/photo','Ảnh sự cố'));
            if(admin&&m.expenseId)card.append(node('p','Khoản bảo trì #'+m.expenseId));
            if(staff&&issue){
                const impact=box('tools-body');
                card.append(button('Xem đơn có thể bị ảnh hưởng',async()=>{
                    const bookings=await apiGet(desk+'/'+m.id+'/impact');
                    impact.replaceChildren(node('p',bookings.length?'Kiểm tra trước khi chuyển phòng sang bảo trì.':'Không có đơn đang giữ, đã xác nhận hoặc đang ở.'));
                    bookings.forEach(b=>impact.append(node('p','BK'+b.bookingId+' · '+date(b.starts)+' → '+date(b.ends))));
                },error),impact);
            }
            if(staff&&['Open','Working'].includes(m.state)){
                const edit=node('details');edit.append(node('summary','Phản hồi và cập nhật'));
                const choices=issue?[m.state==='Open'?'Working':'Resolved']:['Accepted','Rejected'];
                const state=select(edit,'Trạng thái mới',choices.map(key=>[key,labels[key]]));
                const reply=input(edit,'Phản hồi cho khách hoặc lý do từ chối','textarea',m.reply||'');
                const note=input(edit,'Ghi chú nội bộ','text',m.note||'');
                const expense=admin&&issue?input(edit,'Mã khoản chi bảo trì nếu có','number',m.expenseId||''):null;
                edit.append(button('Lưu phản hồi',async()=>{
                    await apiPut(desk+'/'+m.id,{revision:m.revision,state:state.value,reply:required(reply,'phản hồi'),note:note.value,expenseId:expense?.value?Number(expense.value):null});
                    await reload();successToast('Đã cập nhật phản hồi.');
                },error,true));
                card.append(edit);
            }
            card.append(error);log.append(card);
        }
        body.append(log);
    }
    function operations(admin){
        return section('Yêu cầu của khách và sự cố phòng',async(body,reload)=>{
            const scope=admin&&selectedPropertyId()?'?propertyId='+selectedPropertyId():'';
            const data=await apiGet(desk+scope);
            const compose=node('details');compose.append(node('summary','Ghi nhận sự cố tại cơ sở'));
            composer(compose,reload,desk,data.rooms,true);body.append(compose);
            feed(body,data.messages,reload,true,admin);
        });
    }
    return {guest,operations,rebook,calendar};
})();
