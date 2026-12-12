// Illustrations are derived from the room artwork. Prices are rendered from the API.
const RoomPhotos = (() => {
    const codes = new Set([
        '101', '102', '103', '104', '105', '106', '107', '108', '109', '110', '201', '202',
        '203', '204', '205', '206', '207', '208', '209', '210', '301', '303', '304', '305',
        '306', '307', '308', '309', '310', '401', '402', '403', '404', '405', '406', '407',
        '414', '415', '416', '417', '418', '419', '420', '421', '422', '423', '424', '425',
        '426', '427', '501', '502', '503', '504', '505', '506', '507', '508', '509', '510',
        '601', '602', '603', '604', '605', '606', '607', '608', '609', '610', '701', '702',
        '703', '704', '705', '706', '707', '708', '709', '710', '801', '802', '803', '804',
        '805', '806', '807',
    ]);
    const directory = '../css/images/rooms/scenes/';

    function lookup(room) {
        const candidates=room?.coverPhoto?[room.coverPhoto]:room?.photos;
        const images=Array.isArray(candidates)?candidates.filter(p=>p?.source==='property' &&
            Number.isSafeInteger(p.photoId) && p.photoId>0 && Number.isSafeInteger(room.roomId) && p.roomId===room.roomId):[];
        if(images.length)return {images,angles:images.length-1};
        const match=/^(?:(?:DEMO-)?P|ROOM\s*)(\d{3})$/.exec(String(room?.roomCode || '').trim().toUpperCase());
        const number=match?.[1];
        return codes.has(number)?{number,angles:number==='401'?4:5}:null;
    }

    function create(room, {gallery=false}={}) {
        const photo=lookup(room);
        if(!photo)return null;
        const figure = document.createElement(gallery?'figure':'span');
        figure.className='room-photo'+(gallery?' room-photo-gallery':'');
        const main=document.createElement('img');
        main.className='room-photo-visual';
        main.width=768;
        main.height=480;
        main.loading=gallery?'eager':'lazy';
        main.decoding='async';
        const real=photo.images;
        const url=(index,thumb)=>'/api/public/room-photos/'+real[index].photoId+(thumb?'?thumb=true':'');
        const label=(real?'Ảnh phòng · ':'Ảnh minh họa AI · ')+room.roomCode;
        const credit=document.createElement(gallery?'figcaption':'span');
        credit.className='room-photo-credit';
        credit.textContent='Ảnh minh họa AI';
        const unavailable=document.createElement('span');
        unavailable.className='room-photo-unavailable';
        unavailable.hidden=true;
        unavailable.textContent='Hình ảnh chưa tải được.';
        let usingPoster=false;
        let choices;
        main.addEventListener('error',()=>{
            if(!real && !usingPoster){
                usingPoster=true;
                main.removeAttribute('srcset');
                main.alt=label;
                main.style.objectFit='contain';
                main.src='../css/images/rooms/room-'+photo.number+'.webp';
                choices?.remove();
                return;
            }
            main.hidden=true;
            unavailable.hidden=false;
        });

        function select(index) {
            main.hidden=false;
            unavailable.hidden=true;
            main.alt=index?label+' · góc nhìn '+index:label;
            if(real){
                const caption=real[index].caption||'';
                main.alt=caption||label;
                credit.textContent=gallery&&caption?caption:'Ảnh do cơ sở cung cấp';
                main.src=url(index,!gallery);
            } else if(index) {
                main.removeAttribute('srcset');
                main.src=directory+photo.number+'-angle-'+index+'.webp';
            } else {
                main.srcset=directory+photo.number+'-384.webp 384w, '+directory+photo.number+'-768.webp 768w';
                main.sizes=gallery?'(min-width: 1244px) 600px, (min-width: 740px) 52vw, calc(100vw - 36px)':
                    '(min-width: 1244px) 376px, (min-width: 1001px) 31vw, (min-width: 768px) 46vw, calc(100vw - 36px)';
                main.src=directory+photo.number+'-384.webp';
            }
        }

        const frame=document.createElement('span');
        frame.className='room-photo-frame';
        if(gallery) {
            frame.append(main,unavailable);
            figure.append(frame);
        } else figure.append(main,unavailable);
        select(0);
        if(gallery && photo.angles>0) {
            choices=document.createElement('div');
            choices.className='room-photo-choices';
            choices.setAttribute('role','group');
            choices.setAttribute('aria-label','Các góc nhìn phòng '+room.roomCode);
            for(let index=0;index<=photo.angles;index++) {
                const button=document.createElement('button');
                button.type='button';
                button.className='room-photo-choice';
                button.setAttribute('aria-label',index?'Xem góc nhìn '+index:'Xem ảnh chính');
                button.setAttribute('aria-pressed',String(index===0));
                const thumb=document.createElement('img');
                thumb.alt='';
                thumb.className='room-photo-visual';
                thumb.loading='lazy';
                thumb.decoding='async';
                thumb.src=real?url(index,true):directory+photo.number+(index?'-angle-'+index:'-384')+'.webp';
                thumb.addEventListener('error',()=>{
                    thumb.hidden=true;
                    button.textContent=index?'Góc '+index:'Ảnh chính';
                });
                button.append(thumb);
                button.addEventListener('click',()=>{
                    select(index);
                    for(const choice of choices.children)choice.setAttribute('aria-pressed',String(choice===button));
                });
                choices.append(button);
            }
            figure.append(choices);
        }
        figure.append(credit);
        return figure;
    }
    return {lookup,create};
})();
