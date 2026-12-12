// Normalize orientation, WebP and large phone images before sending. The server decodes and re-encodes again.
async function prepareRoomPhoto(file){
    if(file.size>5*1024*1024)throw Error('Mỗi ảnh tối đa 5 MB.');
    const bytes=new Uint8Array(await file.slice(0,12).arrayBuffer());
    const header=String.fromCharCode(...bytes);
    if(!(header.startsWith('\xff\xd8\xff')||header.startsWith('\x89PNG\r\n\x1a\n')||
        (header.startsWith('RIFF')&&header.slice(8)==='WEBP')))throw Error('Chọn ảnh JPEG, PNG hoặc WebP.');
    let image;
    try{image=await createImageBitmap(file);}
    catch{throw Error('Không đọc được ảnh. Kiểm tra lại tệp hoặc thử xuất sang JPEG.');}
    try{
        if(image.width*image.height>40000000 || Math.max(image.width,image.height)>12000)throw Error('Độ phân giải ảnh quá lớn.');
        const scale=Math.min(1,1600/Math.max(image.width,image.height));
        const canvas=document.createElement('canvas');
        canvas.width=Math.max(1,Math.round(image.width*scale));
        canvas.height=Math.max(1,Math.round(image.height*scale));
        const context=canvas.getContext('2d');
        context.fillStyle='#fff';
        context.fillRect(0,0,canvas.width,canvas.height);
        context.drawImage(image,0,0,canvas.width,canvas.height);
        const blob=await new Promise(resolve=>canvas.toBlob(resolve,'image/jpeg',0.9));
        if(!blob)throw Error('Không nén được ảnh. Vui lòng chọn tệp khác.');
        return blob;
    }finally{image.close();}
}

function openRoomPhotos(room){
    if(!roomAdmin())return;
    const el=id=>document.getElementById('album-'+id);
    const endpoint='/admin/rooms/'+room.roomId+'/photos';
    let photos=[],revision='',dirty=false,busy=false,changed=false;
    function message(text,error=false){
        el('status').className=error?'form-error':'text-muted';
        el('status').textContent=text;
    }
    function controls(){
        el('close').disabled=busy;
        el('files').disabled=busy||!revision||dirty||photos.length>=10;
        el('save').disabled=busy||!dirty;
        for(const input of el('list').querySelectorAll('input, button')){
            input.disabled=busy||input.dataset.edge==='true'||(dirty&&input.dataset.delete==='true');
        }
        el('count').textContent=photos.length+' / 10 ảnh';
    }
    function modified(){
        dirty=true;
        message('Lưu các thay đổi trước khi thêm hoặc gỡ ảnh.');
        controls();
    }
    function move(from,to){
        photos.splice(to,0,photos.splice(from,1)[0]);
        render();
        modified();
        el('list').children[to].querySelector('input').focus();
    }
    function render(){
        el('list').replaceChildren();
        photos.forEach((photo,index)=>{
            const item=textNode('div','','album-item');
            const preview=document.createElement('img');
            preview.src='/api/public/room-photos/'+photo.photoId+'?thumb=true';
            preview.alt='Ảnh '+(index+1);
            const content=textNode('div','','album-content');
            const label=textNode('label',(index===0?'Ảnh bìa':'Ảnh '+(index+1))+' · Mô tả');
            const caption=document.createElement('input');
            label.htmlFor=caption.id='caption-'+photo.photoId;
            caption.value=photo.caption;
            caption.maxLength=160;
            caption.placeholder='Ví dụ Ban công hướng ra vườn';
            caption.oninput=()=>{photo.caption=caption.value;modified();};
            const actions=textNode('div','','property-actions');
            const button=(title,onClick,disabled=false)=>{
                const btn=actionButton(title,'btn btn-secondary',onClick);
                btn.dataset.edge=String(disabled);
                actions.append(btn);
                return btn;
            };
            button('Đặt làm bìa',()=>move(index,0),index===0);
            button('Lên',()=>move(index,index-1),index===0);
            button('Xuống',()=>move(index,index+1),index===photos.length-1);
            const remove=button('Gỡ ảnh',async()=>{
                if(busy||dirty||!await askConfirmation('Gỡ ảnh '+(index+1)+' khỏi phòng '+room.roomCode+'? Ảnh sẽ bị xóa khỏi bộ sưu tập.','Gỡ ảnh phòng?'))return;
                await run(async()=>accept(await apiDelete(endpoint+'/'+photo.photoId+'?revision='+encodeURIComponent(revision))),'Đã gỡ ảnh.');
            });
            remove.dataset.delete='true';
            content.append(label,caption,actions);
            item.append(preview,content);
            el('list').append(item);
        });
        controls();
    }
    function accept(data){
        photos=data.photos;
        revision=data.revision;
        dirty=false;
        changed=true;
        render();
    }
    async function run(task,success){
        if(busy)return;
        busy=true;
        controls();
        message('Đang xử lý…');
        try{await task();message(success||(!photos.length?'Chưa có ảnh thật. Hãy chọn ảnh để tải lên.':''));}
        catch(error){message(error.message||'Chưa cập nhật được ảnh. Vui lòng thử lại.',true);}
        finally{busy=false;controls();}
    }
    el('files').onchange=()=>{
        const files=Array.from(el('files').files);
        el('files').value='';
        if(!files.length||busy||dirty)return;
        if(files.length+photos.length>10)return message('Chỉ có thể thêm '+(10-photos.length)+' ảnh nữa.',true);
        run(async()=>{
            for(const [index,file] of files.entries()){
                message('Đang tải ảnh '+(index+1)+' / '+files.length+'…');
                try{accept(await apiPost(endpoint,await prepareRoomPhoto(file)));}
                catch(error){throw Error('Đã tải '+index+' ảnh. Dừng ở '+file.name+'. '+error.message);}
            }
        },'Đã tải lên '+files.length+' ảnh.');
    };
    el('save').onclick=()=>run(async()=>{
        accept(await apiPut(endpoint,{revision,photos:photos.map(({photoId,caption})=>({photoId,caption}))}));
    },'Đã lưu thứ tự và mô tả ảnh.');
    el('close').onclick=async()=>{
        if(busy||dirty&&!await askConfirmation('Thứ tự và mô tả vừa sửa sẽ không được lưu.','Bỏ thay đổi?'))return;
        closeModal();
        if(changed)await loadRooms();
    };
    el('title').textContent='Ảnh phòng · '+room.roomCode;
    render();
    openModal('album-modal');
    run(async()=>{accept(await apiGet(endpoint));changed=false;});
}
