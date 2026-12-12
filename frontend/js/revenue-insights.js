const RevenueTools=(()=>{
    const {node,box,input,select,button,section,required,stat,date}=StayTools;
    function report(){
        return section('Công suất, khách quay lại và dự báo',async(root,reload,error)=>{
            const sites=await apiGet('/admin/properties');
            const filters=box('tools-grid'),output=box('tools-body');
            const site=select(filters,'Cơ sở',sites.map(s=>[s.propertyId,s.propertyName]),selectedPropertyId()||sites[0]?.propertyId);
            const days=select(filters,'Kỳ đối chiếu và dự báo',[[7,'7 ngày'],[30,'30 ngày']],7);
            let version=0;
            site.onchange=days.onchange=()=>{version++;output.replaceChildren();};
            const load=async()=>{
                const id=++version;
                output.replaceChildren();
                const period=days.value,property=required(site,'cơ sở');
                const r=await apiGet('/admin/plus/insights?propertyId='+property+'&days='+period);
                if(id!==version)return;
                const p=r.people;
                const pct=(a,b)=>b?(100*a/b).toLocaleString('vi-VN',{maximumFractionDigits:1})+'%':'—';
                const occupancy=r.capacity?pct(r.sold,r.capacity):'Không mở bán';
                const available=r.occupied.map(minutes=>Math.max(0,r.capacity*60-minutes));
                output.append(node('h3',period+' ngày trước '+r.today+' · Giao dịch thực'),
                    box('tools-grid',stat('Thu trừ hoàn',formatMoney(r.net)),stat('Tài khoản quay lại',pct(p.returningGuests,p.guests)),
                        stat('Thời gian đặt trước',p.leadHours==null?'—':Math.round(p.leadHours)+' giờ')),
                    node('p',p.stays+' lượt trả phòng · '+p.returningGuests+'/'+p.guests+' tài khoản có lần ở trước tại cơ sở. Mỗi tài khoản được tính một lần.'),
                    node('h3',period+' ngày từ '+r.today),
                    box('tools-grid',stat('Công suất qua đêm',occupancy),
                        stat('Số đêm phòng',r.sold+' / '+r.capacity),stat('Đơn theo giờ',(r.minutes/60).toLocaleString('vi-VN',{maximumFractionDigits:1})+' giờ')));
                const cards=box('tools-grid');
                for(const u of r.units){
                    const card=stat(u.unit==='Hour'?'Theo giờ · đã xác nhận':'Qua đêm · đã xác nhận',formatMoney(u.confirmed));
                    card.append(node('p',u.reason||'Dự báo cả kỳ '+formatMoney(u.forecast)));
                    if(u.error!=null)card.append(node('p','Sai số 28 ngày '+u.error+'% · So cùng thứ tuần trước '+u.baseline+'%'));
                    if(u.missing)card.append(node('p',u.missing+' đơn chưa đủ dữ liệu giá.'));
                    cards.append(card);
                }
                output.append(cards,node('p','Giá trị phòng theo ngày trả dự kiến, chưa gồm dịch vụ. Dự báo đã gồm phần đặt trước, dựa trên 8 tuần cùng thứ và lịch sử hủy. Không cộng thêm vào số đã thu.'));
                const hours=node('details'),grid=box('tools-hours');
                hours.append(node('summary','Khung giờ chưa có đơn xác nhận'),node('p','Số giờ phòng còn lại trong từng khung, tính cả đơn theo giờ và qua đêm. Khi bán cần kiểm tra thêm thời gian dọn và giữ chỗ.'),grid);
                available.forEach((minutes,h)=>{
                    const cell=node('div'),meter=node('meter');
                    meter.max=Math.max(1,r.capacity*60);meter.value=minutes;
                    const label=h+'h · '+(minutes/60).toLocaleString('vi-VN',{maximumFractionDigits:1})+' giờ';
                    meter.setAttribute('aria-label',label);
                    cell.append(node('strong',label),meter);grid.append(cell);
                });
                const list=box('tools-log');
                for(const room of r.rooms)list.append(node('p',room.code+' · '+room.appearances+' lượt hiển thị · '+room.reservations+' đơn online'));
                output.append(hours,node('h3','Phòng xuất hiện nhiều trên trang tìm kiếm'),node('p','Đếm lượt xuất hiện ở trang kết quả đầu và đơn trực tuyến còn hiệu lực trong kỳ vừa qua. Hai số được đếm độc lập.'),list,
                    button('Xuất CSV phân tích',()=>{
                        const lines=[['Mã cơ sở',property],['Ngày bắt đầu dự báo',r.today],['Số ngày mỗi kỳ',period],
                            ['Thu ròng',r.net],['Lượt trả phòng',p.stays],['Khách quay lại',p.returningGuests],['Số tài khoản',p.guests],
                            ['Tỷ lệ quay lại',pct(p.returningGuests,p.guests)],['Giờ đặt trước',p.leadHours],
                            ['Đêm đã bán',r.sold],['Đêm mở bán',r.capacity],['Công suất qua đêm',occupancy],['Phút theo giờ',r.minutes]];
                        for(const u of r.units)lines.push([u.unit+' đã xác nhận',u.confirmed],[u.unit+' dự báo',u.forecast??''],
                            [u.unit+' lý do chưa dự báo',u.reason], [u.unit+' sai số (%)',u.error],
                            [u.unit+' sai số cùng thứ tuần trước (%)',u.baseline],[u.unit+' đơn thiếu giá',u.missing]);
                        available.forEach((minutes,h)=>lines.push([h+'h · phút phòng còn lại',minutes]));
                        r.rooms.forEach(x=>lines.push([x.code+' hiển thị',x.appearances],[x.code+' đặt',x.reservations]));
                        downloadCsv('phan-tich-'+property+'-'+r.today+'-'+period+'.csv',[{label:'Chỉ tiêu',value:x=>x[0]},{label:'Giá trị',value:x=>x[1]}],lines);
                    },error));
            };
            filters.append(button('Xem phân tích',load,error,true));root.append(filters,output);
            await load();
        });
    }
    function price(){
        return section('Đề xuất giá qua đêm',async(root,reload,error)=>{
            const rooms=await apiGet('/rooms');
            const fields=box('tools-grid'),preview=box('tools-body');
            const room=select(fields,'Phòng',rooms.map(r=>[r.roomId,r.roomCode+' · '+r.roomName]));
            const day=input(fields,'Đêm áp dụng','date',vietnamToday(1));
            day.min=vietnamToday();day.max=vietnamToday(365);
            let version=0;
            day.oninput=room.onchange=()=>{version++;preview.replaceChildren();};
            const actions={Apply:'Áp dụng',Skip:'Bỏ qua',Undo:'Khôi phục'};
            const show=async()=>{
                const epoch=++version;
                preview.replaceChildren();
                const path='/admin/plus/prices?roomId='+required(room,'phòng')+'&date='+required(day,'ngày');
                const r=await apiGet(path);
                if(version!==epoch)return;
                const controls=box('tools-row');
                preview.append(box('tools-grid',stat('Giá hiện tại',formatMoney(r.base)),stat('Giá đề xuất',formatMoney(r.canApply?r.suggested:r.base)),stat('Phòng đã đặt',r.sold+' / '+r.capacity)),
                    node('strong',r.reason),node('p',r.samples+' lượt trả phòng qua đêm trong 90 ngày · Sàn '+formatMoney(r.floor)+' · Trần '+formatMoney(r.ceiling)),controls);
                function decide(action,title){
                    const token=crypto.randomUUID();
                    controls.append(button(title,async()=>{
                        if(!window.confirm(title+' cho phòng '+r.code+'?'))return;
                        await apiPost(path,{action,version:r.version},token);
                        successToast('Đã lưu quyết định.');
                        if(version===epoch)await show();
                    },error,action==='Apply'));
                }
                if(r.canApply){decide('Apply','Áp dụng '+formatMoney(r.suggested)+' ngày '+day.value);decide('Skip','Bỏ qua ngày '+day.value);}
                if(r.canUndo)decide('Undo','Khôi phục giá trước lần duyệt cho đêm '+day.value);
                const log=box('tools-log');
                for(const h of r.history)log.append(node('p',date(h.decidedAt)+' · '+actions[h.actionName]+' · Đêm '+h.stayDate+' · '+formatMoney(h.rate)));
                if(r.history.length)preview.append(node('h3','Quyết định gần nhất của phòng'),log);
            };
            fields.append(button('Xem đề xuất',show,error,true));root.append(node('p','Giá áp dụng cho một đêm, trước voucher. Phòng còn báo giá hiệu lực sẽ chờ đến khi báo giá được sử dụng hoặc hết hạn.'),fields,preview);
        });
    }
    return {report,price};
})();
