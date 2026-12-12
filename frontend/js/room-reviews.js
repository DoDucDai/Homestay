const RoomReviews=(()=>{
    function score(room){
        const count=room.reviewCount||0;
        return textNode('span',count?'★ '+Number(room.averageRating).toLocaleString('vi-VN',{minimumFractionDigits:1})+' · '+count+' đánh giá':'Chưa có đánh giá',
            'review-score'+(count?'':' empty'));
    }
    function content(review,admin=false){
        const item=textNode('div','','review-entry');
        const stars=textNode('span','★'.repeat(review.rating)+'☆'.repeat(5-review.rating),'review-stars');
        stars.setAttribute('aria-label',review.rating+' trên 5 sao');
        item.append(stars);
        if(review.reviewDate)item.append(textNode('span',review.reviewDate.split('-').reverse().join('/'),'review-date'));
        item.append(textNode('p',review.comment,'review-text'));
        if(review.images?.length){
            const strip=textNode('div','','review-photo-strip');
            for(const photo of review.images){
                const item=textNode('figure','');
                const path=(admin?'/admin/plus':'/public')+'/review-images/'+photo.id;
                item.append(StayTools.image(API_BASE+path,'Ảnh kỳ lưu trú do khách gửi'));
                if(admin){
                    const error=StayTools.feedback();
                    const toggle=StayTools.button(photo.approved?'Ẩn ảnh':'Duyệt ảnh',async()=>{
                        await apiPut(path,{approved:!photo.approved,revision:photo.revision});
                        photo.approved=!photo.approved;photo.revision++;
                        toggle.textContent=photo.approved?'Ẩn ảnh':'Duyệt ảnh';
                        successToast('Đã cập nhật trạng thái ảnh.');
                    },error);
                    item.append(toggle,error);
                }
                strip.append(item);
            }
            item.append(strip);
        }
        if(review.reply){
            const response=textNode('div','','review-response');
            response.append(textNode('strong','Phản hồi của cơ sở'),textNode('p',review.reply,'review-text'));
            item.append(response);
        }
        return item;
    }
    function published(room){
        const root=document.getElementById('room-reviews');
        root.replaceChildren(textNode('h2','Đánh giá từ khách đã ở'),score(room));
        if(!room.reviewCount)return;
        const list=textNode('div','');
        const status=textNode('p','','text-muted');
        status.setAttribute('role','status');
        const more=actionButton('Xem thêm đánh giá','btn btn-secondary',load);
        root.append(list,status,more);
        let before=null;
        async function load(){
            more.disabled=true;
            status.textContent='Đang tải đánh giá…';
            try{
                const query=before?'?beforeId='+before:'';
                const rows=expectList(await roomPublicRead('/api/public/rooms/'+room.roomId+'/reviews'+query));
                rows.forEach(row=>list.append(content(row)));
                before=rows.at(-1)?.reviewId;
                status.textContent='';
                more.hidden=rows.length<10||list.children.length>=room.reviewCount;
                more.textContent='Xem thêm đánh giá';
            }catch(error){status.textContent=error.message;more.textContent='Thử lại';}
            finally{more.disabled=false;}
        }
        load();
    }
    function directions(address){
        if(!address?.trim())return null;
        const link=textNode('a','Chỉ đường trên Google Maps','btn btn-secondary');
        link.href='https://www.google.com/maps/dir/?api=1&destination='+encodeURIComponent(address.trim());
        link.target='_blank';link.rel='noopener noreferrer';
        return link;
    }
    function guest(id){
        const root=textNode('section','','review-guest');
        const endpoint='/guest/bookings/'+id+'/review';
        const status=textNode('p','','text-muted');
        status.setAttribute('role','status');
        function saved(review){
            root.replaceChildren(textNode('h3','Đánh giá của bạn'),content(review));
            if(review.visible!==false && !currentUser?.upgradeDisabled && typeof StayTools!=='undefined'){
                const area=StayTools.box('stay-tools');
                const count=textNode('p',''),error=StayTools.feedback();
                const files=StayTools.input(area,'Thêm ảnh sau khi đánh giá · tối đa 3 ảnh, mỗi ảnh 5 MB','file');
                files.multiple=true;
                let total=review.photoCount||0;
                const upload=StayTools.button('Gửi ảnh để duyệt',async()=>{
                    if(!files.files.length||files.files.length+total>3)throw Error('Chọn từ 1 đến '+(3-total)+' ảnh.');
                    try{
                        for(const file of files.files){
                            const result=await apiPost('/guest/plus/reviews/'+id+'/photos',await prepareRoomPhoto(file));
                            total=result.count;update();
                        }
                        successToast('Đã ghi nhận ảnh. Ảnh cần được duyệt trước khi hiển thị.');
                    }finally{files.value='';update();}
                },error);
                function update(){
                    count.textContent='Đã gửi '+total+'/3 ảnh. Chỉ ảnh được duyệt mới công khai. Tránh để lộ giấy tờ và thông tin cá nhân.';
                    upload.hidden=files.parentElement.hidden=total>=3;
                }
                update();area.append(count,error,upload);root.append(area);
            }
            if(review.visible===false)root.append(textNode('p','Nhận xét đang được ẩn khỏi trang phòng.','text-muted'));
        }
        async function load(){
            root.replaceChildren(status);
            status.textContent='Đang kiểm tra đánh giá…';
            try{
                const review=await apiGet(endpoint);
                if(review.rating){saved(review);return;}
                root.replaceChildren(actionButton('Đánh giá kỳ nghỉ','btn btn-primary',()=>{
                    const form=reviewForm(endpoint,saved,load);
                    root.replaceChildren(form);
                    form.querySelector('button').focus();
                }));
            }catch(error){
                status.textContent=error.message;
                root.append(actionButton('Tải lại đánh giá','btn btn-secondary',load));
            }
        }
        load();
        return root;
    }
    function reviewForm(endpoint,saved,reload){
        const form=textNode('form','','review-form');
        const stars=textNode('div','','review-picker');
        stars.setAttribute('role','group');
        stars.setAttribute('aria-label','Chọn số sao');
        const description=textNode('span','Chọn từ 1 đến 5 sao','text-muted');
        let rating=0,busy=false;
        for(let n=1;n<=5;n++){
            const button=actionButton('★','review-option',()=>{
                rating=n;
                description.textContent=['Rất không hài lòng','Chưa hài lòng','Bình thường','Hài lòng','Rất hài lòng'][n-1];
                Array.from(stars.children).forEach((star,i)=>{
                    star.dataset.filled=String(i<n);
                    star.setAttribute('aria-pressed',String(i+1===n));
                });
                error.textContent='';
            });
            button.setAttribute('aria-label',n+' sao');
            button.setAttribute('aria-pressed','false');
            stars.append(button);
        }
        const comment=document.createElement('textarea');
        comment.id='stay-review-comment';comment.rows=4;comment.maxLength=1000;
        comment.placeholder='Điều gì khiến bạn hài lòng hoặc cần cải thiện?';
        const label=textNode('label','Nhận xét của bạn *');
        label.htmlFor=comment.id;
        const error=textNode('p','','form-error');
        error.setAttribute('role','alert');error.id='stay-review-error';
        comment.setAttribute('aria-describedby',error.id);
        comment.oninput=()=>{error.textContent='';comment.removeAttribute('aria-invalid');};
        const send=textNode('button','Gửi đánh giá','btn btn-primary');
        send.type='submit';
        form.append(textNode('h3','Kỳ nghỉ của bạn thế nào?'),stars,description,label,comment,
            textNode('p','Đánh giá được đăng công khai một lần. Vui lòng bỏ tên riêng, email và số điện thoại.','text-muted'),error,send);
        form.onsubmit=async event=>{
            event.preventDefault();
            if(busy)return;
            if(!rating){error.textContent='Chọn số sao cho kỳ nghỉ.';stars.firstElementChild.focus();return;}
            if(!comment.value.trim()){
                error.textContent='Viết nhận xét trước khi gửi.';comment.setAttribute('aria-invalid','true');comment.focus();return;
            }
            busy=true;error.textContent='';
            const fields=[...stars.children,comment,send];
            fields.forEach(field=>field.disabled=true);
            try{
                const review=await apiPost(endpoint,{rating,comment:comment.value.trim()});
                saved(review);
                successToast('Đã đăng đánh giá. Cảm ơn bạn!');
            }catch(problem){
                if(problem.code==='ALREADY_REVIEWED'){form.remove();await reload();}
                else {error.textContent=problem.message;comment.setAttribute('aria-invalid','true');}
            }finally{busy=false;fields.forEach(field=>field.disabled=false);}
        };
        return form;
    }
    return {score,content,published,directions,guest};
})();
