// NOTE MOCHI: Dựng nút Mochi nổi, chỉ tải bộ chat khi mở lần đầu.
// Luồng chung: sự kiện người dùng → kiểm tra dữ liệu/trạng thái → gọi API hoặc dựng giao diện → cập nhật kết quả.
document.addEventListener('DOMContentLoaded',()=>{
 const wrap=document.createElement('div');wrap.className='ai-mascot-wrap';
 const button=document.createElement('button');button.type='button';button.className='ai-mascot';button.setAttribute('aria-label','Mở chat nhanh với Homestay AI');button.setAttribute('aria-expanded','false');button.setAttribute('aria-controls','ai-quick-panel');
 const mascot=document.createElement('img');mascot.src='/ai/mascot.svg';mascot.alt='';mascot.width=92;mascot.height=108;mascot.className='ai-mascot-image';button.replaceChildren(mascot);
 wrap.append(button);
 const panel=document.createElement('section');panel.id='ai-quick-panel';panel.className='ai-quick-panel';panel.hidden=true;panel.setAttribute('role','region');panel.setAttribute('aria-label','Chat nhanh Homestay AI');
 const head=document.createElement('header');head.className='ai-chat-heading';const title=document.createElement('strong');title.textContent='Homestay AI';const full=document.createElement('a');full.href='assistant.html';full.textContent='Mở trang đầy đủ ↗';const close=document.createElement('button');close.type='button';close.textContent='×';close.setAttribute('aria-label','Đóng chat nhanh');head.append(title,full,close);const host=document.createElement('div');host.className='ai-chat-root';panel.append(head,host);document.body.append(wrap,panel);
 // Nhường chỗ cho nút và liên kết khi cuộn hoặc khi dữ liệu vừa hiển thị.
 let frame;
 function avoidControls(){
  if(frame)return;
  frame=requestAnimationFrame(()=>{
   frame=null;
   const box=wrap.getBoundingClientRect();
   if(!box.width)return;
   const controls=document.querySelectorAll('main :is(a,button,input,select,textarea,summary,[role="button"]),footer :is(a,button)');
   let blocked=false;
   for(const control of controls){
    const rect=control.getBoundingClientRect();
    if(rect.width && rect.height && rect.right>box.left-4 && rect.left<box.right+4 &&
       rect.bottom>box.top-4 && rect.top<box.bottom+4){blocked=true;break;}
   }
   wrap.classList.toggle('is-obstructed',blocked);
  });
 }
 window.addEventListener('resize',avoidControls);
 document.addEventListener('scroll',avoidControls,{passive:true,capture:true});
 new ResizeObserver(avoidControls).observe(document.body);
 const main=document.querySelector('main');
 if(main)new MutationObserver(avoidControls).observe(main,{childList:true,subtree:true,attributes:true,attributeFilter:['hidden','class','open']});
 avoidControls();
 let chat,loading;
 // NOTE MOCHI: Đóng panel chat, cập nhật aria-expanded và trả focus về nút mở.
 function hide(){panel.hidden=true;wrap.classList.remove('is-open');button.setAttribute('aria-expanded','false');button.focus();}
 close.onclick=hide;
 document.addEventListener('keydown',e=>{if(e.key==='Escape'&&!panel.hidden)hide();});
 button.onclick=async()=>{
  if(!panel.hidden){hide();return;}
  panel.hidden=false;wrap.classList.add('is-open');button.setAttribute('aria-expanded','true');
  try{
   if(!window.HomestayChat){if(!loading)loading=new Promise((resolve,reject)=>{const script=document.createElement('script');script.src='/ai/chat-client.js';script.onload=resolve;script.onerror=()=>{loading=null;reject(new Error());};document.head.append(script);});await loading;}
   if(!chat){host.replaceChildren();chat=HomestayChat.mount(host,{compact:true});}if(!panel.hidden)chat.focus();
  }catch{host.textContent='Chưa tải được trợ lý. Vui lòng thử lại.';}
 };
});
