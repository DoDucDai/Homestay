const StayRewards=(()=>{
    const {node,box,input,select,button,section,required,stat,date}=StayTools;
    function wallet(){
        return section('Điểm thưởng và mã ưu đãi của tôi',async(root,reload,error)=>{
            const r=await apiPost('/guest/plus/wallet',{});
            const token=crypto.randomUUID();
            const next=r.earned<r.silver?r.silver:r.earned<r.gold?r.gold:null;
            root.append(box('tools-grid',stat('Điểm khả dụng',r.balance,r.balance<0),stat('Hạng thành viên',r.tier)),
                node('p',next?'Còn '+(next-r.earned)+' điểm để lên hạng '+(next===r.silver?'Bạc':'Vàng')+'.':'Bạn đã đạt hạng Vàng.'),
                node('p','Bạc từ '+r.silver+' điểm · Vàng từ '+r.gold+' điểm tích lũy. Đổi mã không làm giảm hạng.'));
            if(r.enabled){
                root.append(node('p','Tích 1 điểm mỗi '+formatMoney(r.unitAmount)+' tiền phòng sau ưu đãi, khi đã trả phòng và thanh toán đủ. Không tính dịch vụ và giao dịch thử. Hoàn tiền có thể giảm điểm.'),
                    node('p','Mã dùng một lần, có hạn '+r.daysValid+' ngày, cho tiền phòng trên '+formatMoney(r.voucherValue)+'. Mã hết hạn không hoàn điểm.'));
                const confirm=box('tools-row');
                const redeem=button('Đổi '+r.cost+' điểm lấy mã '+formatMoney(r.voucherValue),()=>{
                    confirm.replaceChildren(button('Xác nhận trừ '+r.cost+' điểm',async()=>{
                        const data=await apiPost('/guest/plus/exchange',{revision:r.revision,balance:r.balance},token);
                        await reload();successToast('Đã nhận mã '+data.code);
                    },error,true),button('Hủy',()=>{confirm.replaceChildren();redeem.hidden=false;},error));
                    redeem.hidden=true;
                },error,true);
                redeem.disabled=r.balance<r.cost;root.append(redeem,confirm);
                if(r.balance<0)root.append(node('p','Tạm dừng đổi mã đến khi tích lũy đủ điểm sau hoàn tiền.'));
            }else root.append(node('p','Chương trình tích và đổi điểm chưa mở.'));
            const log=box('tools-log');
            const labels={Ready:'Có thể dùng',Held:'Đang giữ',Used:'Đã dùng',Expired:'Hết hiệu lực'};
            root.append(node('h3','Lịch sử điểm và mã cá nhân'),log);
            if(!r.history.length)log.append(node('p','Chưa có giao dịch điểm.'));
            for(const row of r.history){
                const item=node('article','','tools-item');
                item.append(node('strong',(row.delta>0?'+':'')+row.delta+' điểm · '+date(row.createdAt)));
                if(row.code){
                    item.append(node('p',row.code+' · '+formatMoney(row.discount)+' · '+labels[row.availability]+' · Hạn '+date(row.endsAt)));
                    if(row.availability==='Ready')item.append(button('Sao chép mã',async()=>{
                        await navigator.clipboard.writeText(row.code);successToast('Đã sao chép mã.');
                    },error));
                }else item.append(node('p','Đơn BK'+row.bookingId+(row.delta<0?' · Điều chỉnh sau hoàn tiền':'')));
                log.append(item);
            }
        });
    }
    function policy(){
        return section('Chính sách khách hàng thân thiết',async(root,reload,error)=>{
            const endpoint='/admin/plus/rewards',row=await apiGet(endpoint);
            const form=box('tools-grid'),controls={};
            const state=select(form,'Trạng thái',[['0','Tạm dừng'],['1','Mở chương trình']],row.enabled?'1':'0');
            for(const [key,label] of Object.entries({unitAmount:'Tiền phòng cho 1 điểm (đ)',silver:'Ngưỡng hạng Bạc',gold:'Ngưỡng hạng Vàng',cost:'Điểm cho một mã',voucherValue:'Giá trị mã (đ)',daysValid:'Hạn sử dụng (ngày)'})){
                controls[key]=input(form,label,'number',row[key]);controls[key].min=key==='unitAmount'?1000:1;
            }
            controls.daysValid.max=365;
            root.append(node('p','Áp dụng từ thời điểm lưu cho các lần trả phòng tiếp theo. Điểm xếp hạng là tổng điểm kiếm được sau khi điều chỉnh hoàn tiền. Mã hết hạn không hoàn điểm. Không tính giao dịch thử.'),form,
                button('Lưu chính sách',async()=>{
                    const data={enabled:state.value==='1',revision:row.revision};
                    for(const [key,field] of Object.entries(controls))data[key]=Number(required(field,'số nguyên dương'));
                    if(data.silver>=data.gold)throw Error('Hạng Vàng phải cao hơn hạng Bạc.');
                    await apiPut(endpoint,data);await reload();successToast('Đã lưu chính sách.');
                },error,true));
        });
    }
    return {wallet,policy};
})();
