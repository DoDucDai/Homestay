/* The server computes totals. Stable operation keys survive uncertain responses and reloads. */
const paymentLabels={Cash:'Tiền mặt',ManualTransfer:'Chuyển khoản thủ công',Simulator:'Giả lập',VnpaySandbox:'VNPay Sandbox',Pending:'Chờ xử lý',Succeeded:'Đã ghi nhận',Cancelled:'Đã hủy',Failed:'Không thành công',Review:'Cần đối soát',Receipt:'Phiếu thu',Refund:'Phiếu hoàn',Deposit:'Thu một phần / cọc',Balance:'Thu số còn lại'};
class PaymentLedgerView {
    constructor(root,booking,operations=false){this.root=root;this.booking=booking;this.operations=operations;this.path=(operations?'/bookings/':'/guest/bookings/')+booking;this.busy=false;this.epoch=0;this.storage='homestay-payment-attempt-'+booking+'-'+operations;try{this.attempt=JSON.parse(sessionStorage.getItem(this.storage));}catch{} }
    persist(){try{if(this.attempt)sessionStorage.setItem(this.storage,JSON.stringify(this.attempt));else sessionStorage.removeItem(this.storage);}catch{} }
    async load(){if(this.busy)return;const epoch=++this.epoch;this.root.replaceChildren(textNode('p','Đang tải sổ thanh toán…','work-status'));try{const data=await apiGet(this.path+'/ledger');if(epoch!==this.epoch)return;this.data=data;this.render();}catch(error){if(epoch!==this.epoch)return;this.root.replaceChildren(textNode('p',error.message,'work-status'),actionButton('Thử tải lại','btn btn-secondary',()=>this.load()));} }
    async run(action){if(this.busy)return;this.busy=true;this.root.querySelectorAll('button,input,select,textarea').forEach(n=>n.disabled=true);this.message.textContent='Đang xử lý…';try{await action();this.busy=false;await this.load();this.root.dispatchEvent(new CustomEvent('booking-updated',{bubbles:true,detail:{booking:this.booking}}));}catch(error){this.busy=false;this.render();this.message.textContent=error.message||'Chưa nhận được kết quả. Tải lại để kiểm tra.';} }
    field(form,label,name,type='text',options){const wrap=textNode('label',label),input=document.createElement(options?'select':'input');input.name=name;input.id='payment-'+this.booking+'-'+name+'-'+this.epoch;if(options)for(const [value,title] of options)input.append(selectOption(value,title));else input.type=type;wrap.append(input);form.append(wrap);return input;}
    render(){
        const d=this.data;this.root.replaceChildren(textNode('h2','Sổ thanh toán'));
        const sandbox=d.vnpaySandbox||d.intents.some(intent=>intent.method==='VnpaySandbox');
        if(sandbox)this.root.append(textNode('p','Đơn sử dụng VNPay Sandbox. Số liệu trong đơn là giao dịch thử.','work-notice'));
        if(d.simulated||d.simulatorEnabled)this.root.append(textNode('p','Môi trường giả lập. Các giao dịch ghi “Giả lập” không phải tiền thật.','work-notice'));
        if(d.noShow){
            const info=textNode('section','','work-item');
            info.append(textNode('h3','Khách không đến'),textNode('p',d.noShow.reason),
                textNode('p','Đóng đơn lúc '+stayTimeLabel(d.noShow.recordedAt)+' · Giữ lại '+formatMoney(d.noShow.retainedAmount)));
            if(this.operations)info.append(textNode('p','Người xử lý #'+d.noShow.actorUserId));
            this.root.append(info);
        }
        if(d.voucherCode)this.root.append(textNode('p','Tiền phòng ban đầu '+formatMoney(d.roomSubtotal)+' · Mã '+d.voucherCode+' giảm '+formatMoney(d.discountAmount)));
        if(d.cancellation)this.root.append(textNode('p','Đã chấp thuận hủy · Phí đã chốt '+formatMoney(d.cancellation.fee)));
        const totals=document.createElement('dl');totals.className='work-totals';for(const [label,key] of [['Tổng hiện tại','total'],['Đã thu','received'],['Đã hoàn','refunded'],['Còn phải thu','balanceDue'],['Cần hoàn / đối soát','credit']]){const pair=document.createElement('div');pair.append(textNode('dt',label),textNode('dd',formatMoney(d[key])));totals.append(pair);}this.root.append(totals);
        this.message=textNode('p','','work-status');this.message.setAttribute('role','status');this.message.setAttribute('aria-live','polite');this.root.append(this.message);
        if(this.attempt){this.root.append(textNode('p','Có yêu cầu trước chưa nhận được kết quả. Kiểm tra lại cùng mã để tránh tạo trùng.','work-notice'),actionButton('Kiểm tra yêu cầu trước','btn btn-primary',()=>this.submitAttempt()));}
        else if(!sandbox&&d.balanceDue>0&&['PendingPayment','Confirmed','CheckedIn'].includes(d.bookingStatus)){
            const form=document.createElement('form');form.className='work-form';
            const methods=this.operations?[['Cash',paymentLabels.Cash],['ManualTransfer',paymentLabels.ManualTransfer]]:[['ManualTransfer',paymentLabels.ManualTransfer]];if(d.simulatorEnabled)methods.push(['Simulator',paymentLabels.Simulator]);
            const method=this.field(form,'Phương thức','method','text',methods);
            const purpose=this.field(form,'Khoản thu','purpose','text',this.operations?[['Balance','Số còn lại do hệ thống tính'],['Deposit','Thu một phần / cọc theo thỏa thuận']]:[['Balance','Số còn lại do hệ thống tính']]);
            const amount=this.field(form,'Số tiền thu một phần (VNĐ)','amount','number');amount.min='1';amount.max=d.balanceDue;amount.step='1';amount.parentElement.hidden=true;purpose.addEventListener('change',()=>{amount.parentElement.hidden=purpose.value!=='Deposit';amount.required=purpose.value==='Deposit';});
            const button=textNode('button','Tạo yêu cầu thanh toán','btn btn-primary');button.type='submit';form.append(button);
            form.addEventListener('submit',e=>{e.preventDefault();const body={method:method.value,purpose:purpose.value,expectedTotal:d.total};try{if(purpose.value==='Deposit')body.amount=validMoney(amount.value,'Số tiền',1);}catch(error){this.message.textContent=error.message;return;}this.attempt={key:crypto.randomUUID(),body};this.persist();this.submitAttempt();});this.root.append(form);
            this.root.append(textNode('p',this.operations?'Chỉ xác nhận thu sau khi thực nhận tiền. Chuyển khoản cần mã giao dịch đã đối soát.':'Yêu cầu chuyển khoản chờ cơ sở hướng dẫn và đối soát. Ảnh chuyển tiền không tự xác nhận đã thanh toán.'));
        }
        const intents=textNode('section','');intents.append(textNode('h3','Yêu cầu thanh toán'));
        if(!d.intents.length)intents.append(textNode('p','Chưa có yêu cầu thanh toán.'));
        for(const intent of d.intents){const item=textNode('article','','work-item');item.append(textNode('h3',formatMoney(intent.amount)+' — '+paymentLabels[intent.method]),textNode('span',paymentLabels[intent.status]||intent.status,'work-chip'));
            if(intent.status==='Pending'){
                if(this.operations&&!['Simulator','VnpaySandbox'].includes(intent.method)){
                    const details=document.createElement('details');details.append(textNode('summary','Ghi nhận thực thu'));const form=document.createElement('form');form.className='work-form';
                    const reference=this.field(form,'Mã giao dịch ngân hàng / biên nhận','reference');reference.maxLength=100;reference.required=intent.method==='ManualTransfer';
                    const reason=this.field(form,'Nội dung xác nhận','reason');reason.required=true;reason.maxLength=500;
                    const button=textNode('button','Xác nhận đã nhận '+formatMoney(intent.amount),'btn btn-primary');button.type='submit';form.append(button);form.addEventListener('submit',e=>{e.preventDefault();this.run(()=>apiPost(this.path+'/payment-intents/'+intent.intentId+'/confirm',{receivedAmount:intent.amount,externalReference:reference.value,reason:reason.value}));});details.append(form);item.append(details);
                }
                if(d.simulatorEnabled&&intent.method==='Simulator'){
                    const actions=textNode('div','','work-actions');for(const [outcome,label] of [['Succeeded','Giả lập thành công'],['Failed','Giả lập thất bại'],['Cancelled','Giả lập hủy']])actions.append(actionButton(label,'btn btn-secondary',()=>this.run(()=>apiPost('/simulator/bookings/'+this.booking+'/intents/'+intent.intentId,{outcome}))));item.append(actions);
                }
                item.append(actionButton('Hủy yêu cầu thu','btn btn-secondary',()=>this.run(()=>apiPost(this.path+'/payment-intents/'+intent.intentId+'/cancel',{}))));
            }intents.append(item);
        }this.root.append(intents);
        if(this.operations&&(d.intents.some(i=>i.status==='Review')||d.bookingStatus==='PendingPayment'&&d.balanceDue===0)){
            const form=document.createElement('form');form.className='work-form';const reason=this.field(form,'Kết luận đối soát','reconcileReason');reason.required=true;reason.maxLength=500;const button=textNode('button','Hoàn tất đối soát','btn btn-secondary');button.type='submit';form.append(button,textNode('p','Đơn đã hết hạn hoặc hủy không được xác nhận lại. Khoản dư phải được hoàn trước.'));form.addEventListener('submit',e=>{e.preventDefault();this.run(()=>apiPost(this.path+'/reconcile',{reason:reason.value}));});this.root.append(form);
        }
        const refundSection=textNode('section','');refundSection.append(textNode('h3','Hoàn tiền'));
        if(!sandbox&&d.credit>0&&!d.refunds?.some(r=>r.status==='Pending')){
            const form=document.createElement('form');form.className='work-form';const reason=this.field(form,'Nội dung yêu cầu hoàn','refundReason');reason.required=true;reason.maxLength=500;
            const button=textNode('button','Yêu cầu hoàn số dư '+formatMoney(d.credit),'btn btn-secondary');button.type='submit';form.append(button);let key=crypto.randomUUID();form.addEventListener('submit',e=>{e.preventDefault();this.run(()=>apiPost(this.path+'/refunds',{reason:reason.value},key));});refundSection.append(form);
        }
        for(const refund of d.refunds||[]){const item=textNode('article','','work-item');item.append(textNode('h3',formatMoney(refund.amount)),textNode('p',({Pending:'Đang chờ hoàn — chưa hoàn tiền',Refunded:'Đã hoàn tiền',Rejected:'Yêu cầu chưa được chấp thuận'})[refund.status]),textNode('p',refund.reason));if(refund.resolutionNote)item.append(textNode('p',refund.resolutionNote));
            if(this.operations&&!sandbox&&refund.status==='Pending'){
                const form=document.createElement('form');form.className='work-form';const state=this.field(form,'Kết quả xử lý','refundStatus','text',[['Refunded','Xác nhận đã thực hiện hoàn'],['Rejected','Từ chối để kiểm tra lại']]);
                const method=this.field(form,'Phương thức hoàn','refundMethod','text',d.simulated?[['Simulator','Hoàn giả lập']]:[['ManualTransfer','Chuyển khoản'],['Cash','Tiền mặt']]);const ref=this.field(form,'Mã giao dịch hoàn (bắt buộc nếu chuyển khoản)','refundReference');ref.maxLength=100;const note=this.field(form,'Lý do / nội dung xác nhận','refundNote');note.required=true;note.maxLength=500;const button=textNode('button','Lưu kết quả hoàn tiền','btn btn-primary');button.type='submit';form.append(button);form.addEventListener('submit',e=>{e.preventDefault();this.run(()=>apiPost(this.path+'/refunds/'+refund.refundId+'/resolve',{status:state.value,method:method.value,externalReference:ref.value,reason:note.value}));});item.append(form);
            }refundSection.append(item);
        }if(d.credit>0||d.refunds?.length)this.root.append(refundSection);
        const entries=textNode('section','');entries.append(textNode('h3','Lịch sử tiền'));
        if(!d.entries.length)entries.append(textNode('p',d.legacyInvoice?'Đã có bảng kê thanh toán cũ; dữ liệu giữ nguyên.':'Chưa ghi nhận tiền.'));
        for(const entry of d.entries){const item=textNode('article','','work-item');item.append(textNode('h3',(paymentLabels[entry.kind]||entry.kind)+' '+formatMoney(entry.amount)),textNode('p',paymentLabels[entry.method]+' · '+(entry.document?.createdAt?stayTimeLabel(entry.document.createdAt):'')));if(entry.intentStatus==='Review')item.append(textNode('p','Cần cơ sở đối soát; khoản thu này không tự xác nhận đặt phòng.','work-notice'));if(this.operations)item.append(textNode('p','Người ghi nhận: '+(entry.collectorUserId??'Cổng giả lập')+' · '+(entry.reason||'')));const link=textNode('a','Xem chứng từ');link.href='documents.html?entry='+entry.entryId;item.append(link);entries.append(item);}this.root.append(entries,actionButton('Tải lại sổ tiền','btn btn-secondary',()=>this.load()));
    }
    submitAttempt(){return this.run(async()=>{try{await apiPost(this.path+'/payment-intents',this.attempt.body,this.attempt.key);this.attempt=null;this.persist();}catch(error){if(error.status>=400&&error.status<500&&error.status!==408){this.attempt=null;this.persist();}throw error;}});}
}
