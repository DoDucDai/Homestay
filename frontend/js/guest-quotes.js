// Account-owned quote snapshots. A review never creates a booking or payment.
const guestQuoteState={epoch:0,busy:false,quote:null};
const quoteEl=id=>document.getElementById('guest-quote-'+id);
function voucherError(message=''){
    const input=quoteEl('voucher'),error=quoteEl('voucher-error');
    if(!input||!error)return;
    error.hidden=!message;
    error.textContent=message;
    input.setAttribute('aria-invalid',String(Boolean(message)));
}
function quoteControls(){
    quoteEl('create').disabled=guestQuoteState.busy;
    quoteEl('review').disabled=guestQuoteState.busy||!guestQuoteState.quote||guestQuoteState.quote.state!=='Open'||!quoteEl('ack').checked||Date.parse(guestQuoteState.quote.expiresAt)<=Date.now();
    quoteEl('review').setAttribute('aria-busy',String(guestQuoteState.busy));
    if(typeof confirmationControls==='function')confirmationControls();
}
function quoteLink(id){
    const query=new URLSearchParams(window.location.search);id?query.set('quote',id):query.delete('quote');
    window.history.replaceState(null,'',roomPickerPage()+(query.size?'?'+query.toString():''));
}
function invalidateGuestQuote(){
    if(typeof confirmationChanged==='function')confirmationChanged();
    guestQuoteState.epoch++;guestQuoteState.busy=false;guestQuoteState.quote=null;
    quoteEl('ack').checked=false;quoteEl('panel').hidden=true;quoteEl('content').replaceChildren();quoteLink(null);quoteControls();
    quoteEl('recovery').hidden=true;
}
function quoteText(tag,text){const node=document.createElement(tag);node.textContent=text;return node;}
function showGuestQuote(quote,keepAcknowledgement=false){
    if(!quote||!quote.quoteId||!Number.isInteger(quote.version)||!Array.isArray(quote.lineItems)||!Number.isFinite(Date.parse(quote.expiresAt)))throw Error('Báo giá trả về chưa hợp lệ. Hãy lấy báo giá mới.');
    if(quoteEl('voucher'))quoteEl('voucher').value=quote.voucherCode||'';
    voucherError();
    guestQuoteState.quote=quote;quoteEl('ack').checked=keepAcknowledgement;quoteEl('panel').hidden=false;
    quoteEl('recovery').href=document.getElementById('explore-back-link').href;
    quoteEl('recovery').hidden=!['Expired','Superseded'].includes(quote.state);
    const content=quoteEl('content'),room=quote.room,selection=quote.selection;content.replaceChildren();
    content.append(quoteText('h3',room.roomName+' · '+room.roomCode),quoteText('p',[room.propertyName,room.propertyAddress].filter(Boolean).join(' · ')),
        quoteText('p','Nhận phòng '+stayTimeLabel(selection.scheduledStartAt)+' · Trả phòng '+stayTimeLabel(selection.scheduledEndAt)),
        quoteText('p',quote.guests+' khách'+(selection.startMode==='Now'?' · Nhận ngay theo giờ Việt Nam':'')),
        quoteText('p','Giá có hiệu lực đến '+stayTimeLabel(quote.expiresAt)));
    if(!room.facts?.verified)content.append(quoteText('p','Sức chứa/tiện nghi chưa được cơ sở xác nhận thực tế; cần xác nhận trước khi đặt.'));
    const lines=document.createElement('dl');
    const items=Number(quote.additionalFees)>0?[...quote.lineItems,{label:'Phụ phí',total:quote.additionalFees}]:quote.lineItems;
    for(const item of items){
        const row=document.createElement('div');row.className='guest-quote-row';
        if(item.kind==='discount')row.className+=' guest-quote-discount';
        row.append(quoteText('dt',item.label+(item.unitLabel?' / '+item.unitLabel+' · '+stayTimeLabel(item.serviceAt):'')+(item.quantity?' × '+item.quantity+' · '+exploreMoney(item.unitPrice):'')),quoteText('dd',exploreMoney(item.total)));lines.append(row);
    }
    const total=document.createElement('div');total.className='guest-quote-row guest-quote-total';total.append(quoteText('dt','Tổng cả kỳ'),quoteText('dd',exploreMoney(quote.grandTotal)));lines.append(total);content.append(lines);
    if(quote.voucher){
        const v=quote.voucher;
        const offer=v.discountType==='Fixed'?exploreMoney(v.discountValue):v.discountValue+'% (tối đa '+exploreMoney(v.maxDiscount)+')';
        content.append(quoteText('p','Mã '+quote.voucherCode+' giảm '+offer+' cho tiền phòng. Xem giá chưa giữ lượt. Mã được giữ cùng phòng nếu còn lượt trước '+stayTimeLabel(v.endsAt+'+07:00')+'.'),
            quoteText('p','Khi đổi lịch, mức giảm tối đa bằng tiền phòng mới và không vượt ưu đãi ban đầu. Dịch vụ, gia hạn và phụ phí tính riêng. Hủy sau thanh toán không trả lượt mã.'));
    }
    const policy=quote.stayPolicy;
    const terms=document.createElement('details');terms.className='reservation-terms';
    terms.append(quoteText('summary','Điều kiện giá và lưu trú'),quoteText('p','Qua đêm nhận phòng lúc '+policy.nightCheckin+' và trả lúc '+policy.nightCheckout+'. Miễn phụ thu quá giờ trong '+policy.graceMinutes+' phút. Trả sớm không giảm tiền. Thời gian tính tiền làm tròn lên.'));
    for(const key of ['scope','cancellation','noShow','deposit','services','receiveNow','inventory']){
        if(quote.terms[key])terms.append(quoteText('p',quote.terms[key]));
    }
    content.append(terms);
    quoteEl('status').setAttribute('data-feedback',['Expired','Superseded'].includes(quote.state)?'error':'info');
    quoteEl('status').textContent=quote.state==='Expired'?'Báo giá đã hết hạn. Bấm Xem giá cho lịch này để lấy bản mới.':quote.state==='Superseded'?'Báo giá đã được thay bằng phiên bản mới. Hãy lấy lại báo giá.':quote.state==='Open'?'Giá được kiểm tra lại khi giữ phòng. Khi giữ chỗ thành công, giá được chốt trong thời hạn thanh toán.':'Đọc lịch ở, giá và điều kiện của đặt phòng.';
    quoteLink(quote.quoteId);quoteControls();
    if(typeof confirmationQuoteShown==='function')confirmationQuoteShown(quote);
}
function showQuoteReplacement(oldQuote,replacement){
    const changes=[];
    oldQuote=oldQuote||replacement;
    if(oldQuote.grandTotal!==replacement.grandTotal)changes.push('tổng cả kỳ '+exploreMoney(oldQuote.grandTotal)+' → '+exploreMoney(replacement.grandTotal));
    else if(JSON.stringify(oldQuote.lineItems)!==JSON.stringify(replacement.lineItems))changes.push('các khoản trong báo giá');
    if(JSON.stringify(oldQuote.voucher)!==JSON.stringify(replacement.voucher))changes.push('điều kiện mã giảm giá');
    if(oldQuote.guests!==replacement.guests||JSON.stringify(oldQuote.selection)!==JSON.stringify(replacement.selection))changes.push('lịch ở hoặc số khách');
    if(JSON.stringify(oldQuote.terms)!==JSON.stringify(replacement.terms)||JSON.stringify(oldQuote.stayPolicy)!==JSON.stringify(replacement.stayPolicy))changes.push('điều kiện');
    showGuestQuote(replacement);
    quoteEl('status').textContent='Đã cập nhật '+(changes.length?changes.join(', '):'thông tin phòng')+'. Hãy đọc và đánh dấu lại điều kiện.';
}
function showQuoteRecovery(error){
    if(!['QUOTE_EXPIRED','QUOTE_UNAVAILABLE','QUOTE_VERSION_MISMATCH'].includes(error.code))return;
    quoteEl('status').setAttribute('data-feedback','error');
    guestQuoteState.quote=null;
    quoteEl('ack').checked=false;
    quoteEl('recovery').href=document.getElementById('explore-back-link').href;
    quoteEl('recovery').hidden=false;
    quoteLink(null);
}
function guestQuoteRequest({reportErrors=false,restoring=false}={}){
    if(!roomSearchState.detail)throw Error('Chọn một phòng để xem báo giá.');
    const params=roomSearchParams(),guests=Number(params.get('guests'));
    if(!Number.isInteger(guests)||guests<1||guests>20)throw Error('Nhập số khách trước khi lấy báo giá.');
    const result={roomId:roomSearchState.detail.roomId,guests,includeSuggestions:params.get('includeSuggestions')==='true',services:typeof exploreServicePicker!=='undefined'&&exploreServicePicker?exploreServicePicker.requests(reportErrors,!restoring):[]};
    const voucher=quoteEl('voucher')?.value?.trim();
    if(voucher&&!/^[a-zA-Z0-9][a-zA-Z0-9_-]{0,31}$/.test(voucher)){
        const message='Bắt đầu mã bằng chữ hoặc số. Chỉ dùng chữ không dấu, số, dấu - và _.';
        if(reportErrors){voucherError(message);quoteEl('voucher').focus();}
        throw Object.assign(Error(message),{fieldReported:reportErrors});
    }
    if(voucher)result.voucherCode=voucher.toUpperCase();
    for(const key of ['propertyId','billingUnit','checkinDate','checkoutDate','checkinAt','checkoutAt','startMode','durationMinutes'])if(params.has(key))result[key]=params.get(key);
    return result;
}
function quoteMatchesCurrentChoice(quote){
    const request=guestQuoteRequest({restoring:true}),selection=quote.selection;
    const services=quote.lineItems.filter(item=>item.kind==='service');
    if(quote.state==='Open'&&(request.services.length!==services.length||!request.services.every(item=>services.some(line=>
        line.serviceId===item.serviceId&&line.quantity===item.quantity&&Date.parse(line.serviceAt)===Date.parse(item.serviceAt)))))return false;
    if(request.roomId!==quote.room.roomId||request.guests!==quote.guests||request.includeSuggestions!==quote.includeSuggestions||request.billingUnit!==selection.billingUnit)return false;
    if(request.propertyId&&Number(request.propertyId)!==quote.room.propertyId)return false;
    if(request.billingUnit==='Night')return request.checkinDate===selection.scheduledStartAt.slice(0,10)&&request.checkoutDate===selection.scheduledEndAt.slice(0,10);
    if((request.startMode||'Scheduled')!==selection.startMode)return false;
    return request.startMode==='Now'?Number(request.durationMinutes)===selection.durationMinutes:Date.parse(request.checkinAt)===Date.parse(selection.scheduledStartAt)&&Date.parse(request.checkoutAt)===Date.parse(selection.scheduledEndAt);
}
async function createGuestQuote(){
    if(guestQuoteState.busy)return;
    quoteNeedsGuests=true;
    let request;
    try {
        request=guestQuoteRequest({reportErrors:true});
        searchFeedback.refresh();
    } catch(error) {
        formStatus(quoteEl('status'),error.message,true);
        if (error.fieldReported || !searchFeedback.check()) return;
        quoteEl('panel').hidden=false;
        quoteEl('title').focus();
        return;
    }
    const epoch=++guestQuoteState.epoch;guestQuoteState.busy=true;guestQuoteState.quote=null;quoteEl('ack').checked=false;quoteEl('content').replaceChildren();quoteEl('panel').hidden=false;formStatus(quoteEl('status'),'Đang kiểm tra phòng và tính báo giá…');quoteControls();
    quoteEl('title').focus();
    try{
        const user=await checkLogin();
        if(epoch!==guestQuoteState.epoch)return;
        const query=roomSearchParams();query.set('room',String(request.roomId));query.set('search','1');
        const alternative=new URLSearchParams(window.location.search).get('from')==='alternative';
        if(alternative)query.set('from','alternative');
        window.history.replaceState(null,'',roomPickerPage()+'?'+query.toString());
        if(!user){
            try{sessionStorage.setItem('homestay-reservation-services',JSON.stringify({query:query.toString(),services:request.services,voucherCode:request.voucherCode}));}catch{}
            goToLogin();return;
        }
        const quote=await apiPost('/guest/quotes'+(alternative?'?from=alternative':''),request,globalThis.crypto?.randomUUID?.());if(epoch!==guestQuoteState.epoch)return;showGuestQuote(quote);
    }catch(error){if(epoch===guestQuoteState.epoch){formStatus(quoteEl('status'),error.message||'Chưa lấy được báo giá. Hãy thử lại.',true);showQuoteRecovery(error);quoteLink(null);
        if(error.code?.startsWith('VOUCHER_')&&quoteEl('voucher')){
            voucherError(error.message);
            quoteEl('voucher').focus();
        }else quoteEl('title').focus();}}
    finally{if(epoch===guestQuoteState.epoch){guestQuoteState.busy=false;quoteControls();}}
}
async function reviewGuestQuote(){
    const quote=guestQuoteState.quote;
    if(guestQuoteState.busy||!quote||quote.state!=='Open'||!quoteEl('ack').checked)return;
    const epoch=++guestQuoteState.epoch;guestQuoteState.busy=true;quoteControls();
    try{
        const result=await apiPost('/guest/quotes/'+quote.quoteId+'/review',{expectedVersion:quote.version});if(epoch!==guestQuoteState.epoch)return;
        showGuestQuote(result,quoteEl('ack').checked);quoteEl('status').textContent=result.message;
        if(result.reviewedSelection?.startMode==='Now')quoteEl('status').textContent+=' Lịch nhận ngay vừa kiểm tra: '+stayTimeLabel(result.reviewedSelection.scheduledStartAt)+' → '+stayTimeLabel(result.reviewedSelection.scheduledEndAt)+'.';
    }catch(error){
        if(epoch!==guestQuoteState.epoch)return;
        if(error.replacementQuote)showQuoteReplacement(quote,error.replacementQuote);
        else{formStatus(quoteEl('status'),error.message||'Chưa kiểm tra được. Hãy thử lại.',true);showQuoteRecovery(error);}
    }finally{if(epoch===guestQuoteState.epoch){guestQuoteState.busy=false;quoteControls();}}
}
async function restoreGuestQuote(id){
    const epoch=++guestQuoteState.epoch;guestQuoteState.busy=true;quoteControls();
    try{const quote=await apiGet('/guest/quotes/'+encodeURIComponent(id));if(epoch!==guestQuoteState.epoch)return;if(typeof exploreServicePicker!=='undefined'&&exploreServicePicker){exploreServicePicker.restore(quote.lineItems);updateGuestServiceEstimate();}if(!quoteMatchesCurrentChoice(quote))throw Error('Lựa chọn hiện tại khác báo giá đã lưu. Hãy lấy báo giá mới.');showGuestQuote(quote);}
    catch(error){if(epoch===guestQuoteState.epoch){quoteEl('panel').hidden=false;formStatus(quoteEl('status'),error.message,true);quoteLink(null);}}
    finally{if(epoch===guestQuoteState.epoch){guestQuoteState.busy=false;quoteControls();}}
}
quoteEl('voucher')?.addEventListener('input',()=>{voucherError();invalidateGuestQuote();});
quoteEl('create').addEventListener('click',createGuestQuote);quoteEl('review').addEventListener('click',reviewGuestQuote);quoteEl('ack').addEventListener('change',quoteControls);
setInterval(()=>{if(guestQuoteState.quote&&guestQuoteState.quote.state==='Open'&&Date.parse(guestQuoteState.quote.expiresAt)<=Date.now()){showQuoteRecovery({code:'QUOTE_EXPIRED'});quoteEl('status').textContent='Báo giá đã hết hạn. Hãy lấy báo giá mới.';quoteControls();}},1000);
