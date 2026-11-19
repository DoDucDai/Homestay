// NOTE MOCHI: Bộ chat dùng chung cho trang Mochi và widget, tự kiểm tra phiên/CSRF trước khi gửi câu hỏi.
// Luồng chung: sự kiện người dùng → kiểm tra dữ liệu/trạng thái → gọi API hoặc dựng giao diện → cập nhật kết quả.
/* Shared by the dedicated assistant page and the floating quick chat. */
window.HomestayChat={
 bookingHref({checkin='',checkout='',roomId=null}={}){
  const query=new URLSearchParams();
  if(roomId)query.set('room',String(roomId));
  if(checkin||checkout)query.set('billingUnit','Night');
  if(checkin)query.set('checkinDate',checkin);
  if(checkout)query.set('checkoutDate',checkout);
  if(checkin&&checkout&&checkin<checkout)query.set('search','1');
  return 'explore.html'+(query.size?'?'+query:'');
 },
 mount(host,{compact=false,onChange=()=>{},onBusy=()=>{},onDatesChange=()=>{}}={}){
 const el=(tag,text,cls)=>{const n=document.createElement(tag);if(text)n.textContent=text;if(cls)n.className=cls;return n;};
 let busy=false,disposed=false,messages=[];
 const snapshot=()=>({messages:messages.map(m=>({...m})),checkin:fields.checkin.value,checkout:fields.checkout.value});
 const log=el('div','','ai-thread');log.setAttribute('role','log');log.setAttribute('aria-live','polite');log.setAttribute('aria-label','Cuộc trò chuyện với Homestay AI');
 const dates=el('div','','ai-dates');const fields={};
 for(const [key,title]of[['checkin','Ngày nhận'],['checkout','Ngày trả']]){const label=el('label',title);const input=document.createElement('input');input.type='date';input.min=new Date(Date.now()+7*3600000).toISOString().slice(0,10);label.append(input);dates.append(label);fields[key]=input;}
 const form=el('form','','ai-composer');const input=el('textarea');input.required=true;input.maxLength=1800;input.placeholder='Hỏi về phòng và kỳ nghỉ của bạn…';input.setAttribute('aria-label','Tin nhắn cho trợ lý');input.rows=compact?2:1;
 const send=el('button','Gửi ↗','ai-send');send.type='submit';form.append(input,send);
 // NOTE MOCHI: Điều chỉnh chiều cao ô chat theo nội dung/độ rộng để không che phần đang nhập.
 function resizeInput(){
  if(!input.clientWidth)return;
  input.style.height='auto';input.style.height=input.scrollHeight+'px';
 }
 input.addEventListener('input',()=>{
  resizeInput();
  if(input.selectionStart===input.selectionEnd&&input.selectionEnd===input.value.length)send.scrollIntoView({block:'nearest'});
 });
 let inputWidth=0;
 const inputObserver=new ResizeObserver(()=>{if(input.clientWidth!==inputWidth){inputWidth=input.clientWidth;resizeInput();}});
 inputObserver.observe(form);
 const status=el('p','','ai-chat-status');status.setAttribute('role','status');
 const suggestions=el('div','','ai-prompts');
 for(const question of ['Tìm phòng trống cho tôi','Đặt phòng như thế nào?','Khi nào cần thanh toán giữ chỗ?']){const button=el('button',question);button.type='button';button.onclick=()=>{input.value=question;resizeInput();input.focus();};suggestions.append(button);}
 // NOTE MOCHI: Thêm tin nhắn người dùng/trợ lý bằng textContent, cập nhật cuộn và giữ nội dung là văn bản.
 function append(role,text){const row=el('article','', 'ai-message ai-message-'+role);row.append(el('small',role==='user'?'Bạn':'Homestay AI'),el('p',text));log.append(row);log.scrollTop=log.scrollHeight;return row;}
 // NOTE MOCHI: Đính kèm danh sách tên/phiên bản tài liệu mà server dùng để trả lời.
 function addSources(row,sources){if(Array.isArray(sources)&&sources.length){const details=el('details');details.append(el('summary','Nguồn tham khảo · '+sources.length),el('p',sources.map(s=>s.title+' · v'+s.version).join('\n')));row.append(details);}}
 const welcome=append('assistant','Tôi là Mochi, trợ lý Homestay. Chọn ngày để tìm phòng trống, hoặc hỏi tôi về cách đặt phòng nhé.');
 if(!compact){welcome.classList.add('ai-welcome');const portrait=el('img');portrait.src='/ai/mascot.svg';portrait.alt='Mochi chào bạn';portrait.width=90;portrait.height=106;welcome.prepend(portrait,el('h2','Một khoảng nghỉ, bắt đầu từ đây.'));}
 const dateControl=el('details','',compact?'ai-quick-dates':'ai-stay-picker');
 const dateSummary=el('summary','Ngày lưu trú · chọn khi tìm phòng');dateControl.append(dateSummary,dates);
 const handoff=el('a','Đặt phòng trực tiếp','ai-booking-link');
 function updateDates(){
  const {checkin,checkout}=snapshot();
  dateSummary.textContent=checkin&&checkout?'Ngày lưu trú · '+checkin+' → '+checkout:'Ngày lưu trú · chọn khi tìm phòng';
  handoff.href=HomestayChat.bookingHref({checkin,checkout});
  onDatesChange(handoff.href);
 }
 dates.addEventListener('change',updateDates);
 host.append(dateControl,log,suggestions,form,status);
 if(compact)host.append(handoff);
 updateDates();
 function offerBooking(message,checkin,checkout){
  const link=el('a','Đặt phòng trực tiếp');
  link.href=HomestayChat.bookingHref({checkin,checkout});
  status.replaceChildren(el('span',message+' '),link);
 }
 resizeInput();
 // NOTE MOCHI: Khóa gửi lặp, kiểm tra phiên, lấy CSRF, gửi câu hỏi/ngày đến API và hiển thị trả lời/nguồn/phòng do backend trả.
 async function ask(){
  const message=input.value.trim();if(!message||busy)return;
  const checkin=fields.checkin.value,checkout=fields.checkout.value;
  busy=true;onBusy(true);send.disabled=true;suggestions.querySelectorAll('button').forEach(b=>b.disabled=true);status.textContent='Đang tìm thông tin…';
  try{
   const signal=AbortSignal.timeout(58000);
   const response=await fetch('/api/auth/me',{credentials:'include',cache:'no-store',signal});
   if(response.status===401){offerBooking('Đăng nhập để trò chuyện.',checkin,checkout);const login=el('a','Đăng nhập');login.href='login.html?next='+encodeURIComponent('/pages/assistant.html');status.prepend(login,document.createTextNode(' · '));return;}
   if(!response.ok)throw new Error('Chưa kiểm tra được phiên đăng nhập. Vui lòng thử lại.');
   host.classList.add('is-conversation');dateControl.open=false;append('user',message);input.value='';resizeInput();messages.push({role:'user',text:message});onChange(snapshot());
   const csrfResponse=await fetch('/api/auth/csrf',{credentials:'include',cache:'no-store',signal});if(!csrfResponse.ok)throw new Error('Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.');const csrf=await csrfResponse.json();
   const result=await fetch('/api/assistant/chat',{method:'POST',credentials:'include',headers:{'Content-Type':'application/json','X-CSRF-TOKEN':csrf.token},body:JSON.stringify({message,checkin,checkout}),signal});
   const data=await result.json();if(!result.ok||data.success===false)throw new Error(data.message||'Chưa nhận được phản hồi.');if(disposed)return;
   const row=append('assistant',data.answer);
   addSources(row,data.sources);messages.push({role:'assistant',text:data.answer,sources:data.sources||[]});onChange(snapshot());
   for(const room of data.rooms||[]){const card=el('div','','ai-room');const amount=Number(room.estimatedRoomTotal),nights=Number(room.nights);const price=Number.isSafeInteger(amount)&&amount>0&&Number.isInteger(nights)&&nights>0?amount.toLocaleString('vi-VN')+' đ / '+nights+' đêm · Chưa gồm dịch vụ':room.nightlyPricing?'Ngày thường '+Number(room.price).toLocaleString('vi-VN')+' đ/đêm · Cuối tuần '+Number(room.nightlyPricing.weekendPrice).toLocaleString('vi-VN')+' đ/đêm':Number(room.price).toLocaleString('vi-VN')+' đ/đêm';card.append(el('strong',room.roomCode+' · '+room.roomName),el('p',price));const link=el('a','Chọn phòng này ↗');
    link.href=HomestayChat.bookingHref({roomId:room.roomId,checkin,checkout});card.append(link);row.append(card);}
   status.textContent='Thông tin cần được kiểm tra lại trước khi xác nhận đặt phòng.';log.scrollTop=log.scrollHeight;
  }catch(error){
   if(!disposed)offerBooking(error.name==='TimeoutError'?'Trợ lý phản hồi quá lâu.':error.message||'Chưa kết nối được trợ lý.',checkin,checkout);
  }finally{busy=false;onBusy(false);send.disabled=false;suggestions.querySelectorAll('button').forEach(b=>b.disabled=false);}
 }
 form.addEventListener('submit',event=>{event.preventDefault();ask();});
 input.addEventListener('keydown',event=>{if(event.key==='Enter'&&!event.shiftKey&&!event.isComposing){event.preventDefault();ask();}});
 return {newChat(){if(busy)return false;messages=[];host.classList.remove('is-conversation');log.replaceChildren(welcome);status.textContent='';input.value='';resizeInput();fields.checkin.value='';fields.checkout.value='';updateDates();return true;},restore(saved){if(busy)return false;messages=saved.messages.map(m=>({...m}));log.replaceChildren();host.classList.toggle('is-conversation',messages.length>0);for(const m of messages){const row=append(m.role,m.text);addSources(row,m.sources);}fields.checkin.value=saved.checkin||'';fields.checkout.value=saved.checkout||'';updateDates();dateControl.open=false;input.value='';resizeInput();status.textContent='Đang xem lịch sử. Chọn lại ngày để kiểm tra phòng và giá hiện tại.';log.scrollTop=log.scrollHeight;return true;},focus(){input.focus();},dispose(){disposed=true;inputObserver.disconnect();}};
}};
