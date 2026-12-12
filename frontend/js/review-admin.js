document.addEventListener('DOMContentLoaded',async()=>{
    if((await checkLogin())?.role!=='admin')return;
    const el=id=>document.getElementById('reviews-'+id);
    const list=el('list'),more=el('more'),status=el('status'),filter=el('filter');
    let version=0,before=null;
    function card(row){
        const article=textNode('article','','card review-admin');
        const heading=textNode('div','','reviews-toolbar');
        heading.append(textNode('h2',row.roomCode+' · '+row.roomName),textNode('span',row.visible?'Công khai':'Đã ẩn',row.visible?'badge badge-available':'badge badge-neutral'));
        article.append(heading,textNode('p',row.propertyName,'text-muted'),RoomReviews.content(row,true));
        if(row.lastReason)article.append(textNode('p','Lý do nội bộ gần nhất · '+row.lastReason,'text-muted'));
        const actions=textNode('div','','reviews-actions');
        const reply=actionButton(row.reply?'Sửa phản hồi':'Phản hồi','btn btn-primary',()=>edit(true));
        const visibility=actionButton(row.visible?'Ẩn nhận xét':'Khôi phục','btn btn-secondary',()=>edit(false));
        actions.append(reply,visibility);
        article.append(actions);
        function edit(respond){
            actions.hidden=true;
            const form=textNode('form','','review-form');
            const label=textNode('label',respond?'Phản hồi của cơ sở':row.visible?'Lý do ẩn (chỉ admin xem)':'Lý do khôi phục (chỉ admin xem)');
            const message=document.createElement('textarea');
            label.htmlFor=message.id='moderate-'+row.reviewId;
            message.maxLength=respond?1000:300;
            message.rows=3;
            message.value=respond?row.reply||'':'';
            const error=textNode('p','','form-error');
            error.setAttribute('role','alert');
            const cancel=actionButton('Hủy','btn btn-secondary',()=>{form.remove();actions.hidden=false;(respond?reply:visibility).focus();});
            const save=textNode('button',respond?'Lưu phản hồi':row.visible?'Xác nhận ẩn':'Xác nhận khôi phục','btn btn-primary');
            save.type='submit';
            const buttons=textNode('div','','reviews-actions');
            buttons.append(save,cancel);form.append(label,message,error,buttons);
            article.append(form);message.focus();
            form.onsubmit=async event=>{
                event.preventDefault();
                if(save.disabled)return;
                const text=message.value.trim();
                if(!text){error.textContent=respond?'Nhập phản hồi cho khách.':'Nhập lý do thay đổi.';message.focus();return;}
                save.disabled=cancel.disabled=message.disabled=true;
                error.textContent='';
                const body=respond?{reply:text}:{visible:!row.visible,reason:text};
                try{
                    const data=await apiPut('/admin/reviews/'+row.reviewId+(respond?'/reply':'/visibility'),{...body,revision:row.revision});
                    row.revision=data.revision;
                    if(respond)row.reply=text;
                    else{row.visible=!row.visible;row.lastReason=text;}
                    const excluded=filter.value==='unanswered'||filter.value==='hidden'&&row.visible||filter.value==='visible'&&!row.visible;
                    if(excluded)article.remove();else article.replaceWith(card(row));
                    status.textContent=list.children.length||!more.hidden?'':'Chưa có đánh giá phù hợp.';
                    successToast(respond?'Đã lưu phản hồi.':row.visible?'Đã khôi phục đánh giá.':'Đã ẩn đánh giá.');
                }catch(problem){error.textContent=problem.message;}
                finally{save.disabled=cancel.disabled=message.disabled=false;}
            };
        }
        return article;
    }
    async function load(append=false){
        const request=++version;
        if(!append){list.replaceChildren();before=null;more.hidden=true;}
        more.disabled=true;
        status.textContent='Đang tải đánh giá…';
        const query=new URLSearchParams({filter:filter.value});
        if(selectedPropertyId())query.set('propertyId',selectedPropertyId());
        if(before)query.set('beforeId',before);
        try{
            const rows=expectList(await apiGet('/admin/reviews?'+query));
            if(request!==version)return;
            list.append(...rows.map(card));
            before=rows.at(-1)?.reviewId;
            more.hidden=rows.length<20;
            status.textContent=list.children.length?'':'Chưa có đánh giá phù hợp.';
        }catch(error){if(request===version)status.textContent=error.message;}
        finally{if(request===version)more.disabled=false;}
    }
    el('reload').onclick=()=>load();
    more.onclick=()=>load(true);
    filter.onchange=()=>load();
    await load();
});
