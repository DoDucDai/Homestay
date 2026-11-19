let cashflowVersion=0;
function invalidateCashflow(){
    cashflowVersion++;
    document.getElementById('cashflow-summary').textContent='Chọn kỳ rồi bấm Xem tháng.';
}
async function loadCashflow(){
    const version=++cashflowVersion;
    const root=document.getElementById('cashflow-summary');
    const month=Number(document.getElementById('stat-month').value),year=Number(document.getElementById('stat-year').value);
    root.textContent='Đang tải sổ tiền…';
    try{
        const result=await apiGet('/statistics/cashflow?month='+month+'&year='+year);
        if(version!==cashflowVersion)return;
        root.replaceChildren();
        for(const [key,label] of [['received','Thu'],['refunded','Hoàn'],['net','Thu ròng'],['fees','Phí hủy đã thỏa thuận']]){
            root.append(textNode('p',label+': '+formatMoney(BigInt(result[key]))));
        }
        if(result.noShowFees&&BigInt(result.noShowFees)>0n) {
            root.append(textNode('p','Giữ lại do khách không đến: '+formatMoney(BigInt(result.noShowFees))));
        }
        if(result.unassigned && Object.values(result.unassigned).some(v=>BigInt(v)!==0n)) {
            const u=result.unassigned;
            root.append(textNode('p','Trong tổng trên, chứng từ cũ chưa xác định cơ sở gồm thu '+formatMoney(BigInt(u.received))
                +', hoàn '+formatMoney(BigInt(u.refunded))+' và phí hủy '+formatMoney(BigInt(u.fees))+'.'));
        }
    }catch(error){if(version===cashflowVersion)root.textContent=error.message;}
}
