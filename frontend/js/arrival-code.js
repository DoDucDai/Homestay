// ISO QR version 2-L, byte mode, mask 0. Only our 32 ASCII hex characters fit this encoder.
function arrivalMatrix(token){
    if(!/^[0-9a-f]{32}$/.test(token))throw Error('Mã nhận phòng không hợp lệ.');
    const bits=[];
    const push=(n,count)=>{for(let i=count-1;i>=0;i--)bits.push((n>>i)&1);};
    push(4,4);push(32,8);
    for(const ch of token)push(ch.charCodeAt(0),8);
    push(0,4);
    // Ten Reed-Solomon parity bytes in GF(256).
    function multiply(a,b){
        let result=0;
        while(b){
            if(b&1)result^=a;
            a=(a<<1)^((a&128)?0x11d:0);
            b>>=1;
        }
        return result;
    }
    let generator=[1];
    for(let i=0,root=1;i<10;i++,root=multiply(root,2)){
        const next=[...generator,0];
        generator.forEach((v,j)=>next[j+1]^=multiply(v,root));
        generator=next;
    }
    const parity=Array(10).fill(0);
    for(let i=0;i<272;i+=8){
        const factor=bits.slice(i,i+8).reduce((v,b)=>v*2+b,0)^parity.shift();
        parity.push(0);
        for(let j=0;j<10;j++)parity[j]^=multiply(generator[j+1],factor);
    }
    parity.forEach(n=>push(n,8));
    const grid=Array.from({length:25},()=>Array(25).fill(null));
    for(let i=0;i<25;i++)grid[6][i]=grid[i][6]=1-(i%2);
    for(const [x,y,radius] of [[3,3,4],[21,3,4],[3,21,4],[18,18,2]]){
        for(let dy=-radius;dy<=radius;dy++)for(let dx=-radius;dx<=radius;dx++){
            const d=Math.max(Math.abs(dx),Math.abs(dy));
            if(grid[y+dy]?.[x+dx]!==undefined)grid[y+dy][x+dx]=Number(radius===2?d!==1:d!==2&&d!==4);
        }
    }
    for(let i=0;i<15;i++){
        const bit=(0x77c4>>i)&1;
        grid[i<6?i:i<8?i+1:10+i][8]=bit;
        grid[8][i<8?24-i:i===8?7:14-i]=bit;
    }
    grid[17][8]=1;
    let k=0,up=true;
    for(let right=24;right>0;right-=2,up=!up){
        if(right===6)right--;
        for(let row=0;row<25;row++){
            const y=up?24-row:row;
            for(const x of [right,right-1])if(grid[y][x]===null)
                grid[y][x]=(bits[k++]||0)^Number((x+y)%2===0);
        }
    }
    return grid;
}

function arrivalPass(id){
    const box=textNode('section','','arrival-pass'),message=textNode('p',''),image=document.createElement('canvas');
    message.setAttribute('role','status');
    image.width=image.height=330;
    image.setAttribute('aria-label','Mã QR dùng một lần để mở hồ sơ tại lễ tân');
    image.setAttribute('role','img');
    let timer;
    function hide(){
        clearInterval(timer);
        image.hidden=true;
        image.width=330;
        close.hidden=true;
        message.textContent='';
    }
    const close=actionButton('Ẩn mã','btn btn-secondary',hide);
    const issue=actionButton('Hiện mã nhận phòng','btn btn-primary',async()=>{
        if(issue.disabled)return;
        hide();
        issue.disabled=true;
        message.textContent='Đang tạo mã…';
        try{
            const sent=performance.now();
            const data=await apiPost('/guest/bookings/'+id+'/arrival-code',{});
            if(!box.isConnected)return;
            const grid=arrivalMatrix(data.token);
            const ctx=image.getContext('2d');
            ctx.fillStyle='#fff';ctx.fillRect(0,0,330,330);
            ctx.fillStyle='#000';
            grid.forEach((row,y)=>row.forEach((v,x)=>{if(v)ctx.fillRect(40+x*10,40+y*10,10,10);}));
            image.hidden=close.hidden=false;
            issue.textContent='Tạo mã mới';
            const deadline=sent+Date.parse(data.expiresAt)-Date.parse(data.issuedAt);
            const tick=()=>{
                const seconds=Math.ceil((deadline-performance.now())/1000);
                if(!box.isConnected||document.hidden||!(seconds>0)){
                    hide();
                    if(seconds<=0)message.textContent='Mã đã hết hạn. Bạn có thể tạo mã mới.';
                    return;
                }
                message.textContent='Còn '+seconds+' giây · Mã quét một lần. Vui lòng xuất trình giấy tờ cho lễ tân.';
            };
            timer=setInterval(tick,1000);tick();
        }catch(error){message.textContent=error.message;}
        finally{issue.disabled=false;}
    });
    hide();
    box.append(issue,close,image,message);
    return box;
}

function initArrivalReader(user){
    const el=id=>document.getElementById('arrival-'+id);
    const video=el('camera'),notice=el('notice'),input=el('input');
    let epoch=0,busy=false;
    function stop(){
        epoch++;
        for(const track of video.srcObject?.getTracks()||[])track.stop();
        video.srcObject=null;
        video.hidden=el('stop').hidden=true;
        el('start').disabled=busy;
    }
    async function find(body){
        if(busy)return;
        busy=true;stop();
        el('find').disabled=true;
        notice.textContent='Đang kiểm tra đơn…';
        try{
            if(user.role==='admin'&&selectedPropertyId())body.propertyId=selectedPropertyId();
            const booking=await apiPost('/desk/arrival-lookup',body);
            input.value='';
            notice.textContent='Đã tìm thấy BK'+booking.bookingId+'. Đối chiếu giấy tờ trước khi nhận phòng.';
            await showFrontDesk(booking);
        }catch(error){notice.textContent=error.message;}
        finally{busy=false;el('start').disabled=el('find').disabled=false;}
    }
    el('form').onsubmit=event=>{
        event.preventDefault();
        const value=input.value.trim();
        if(!value){notice.textContent='Nhập mã đặt phòng hoặc quét mã QR.';input.focus();return;}
        find(/^[0-9a-f]{32}$/.test(value)?{token:value}:{reference:value});
    };
    el('stop').onclick=()=>{stop();notice.textContent='Đã tắt camera.';};
    el('start').onclick=async()=>{
        stop();
        const session=epoch;
        el('start').disabled=true;el('stop').hidden=false;
        notice.textContent='Đang mở camera…';
        try{
            const reader=new BarcodeDetector({formats:['qr_code']});
            const stream=await navigator.mediaDevices.getUserMedia({video:{facingMode:{ideal:'environment'}},audio:false});
            if(epoch!==session){stream.getTracks().forEach(t=>t.stop());return;}
            video.srcObject=stream;video.hidden=false;
            await video.play();
            if(epoch!==session)return;
            notice.textContent='Đưa mã QR nhận phòng vào khung hình.';
            const until=Date.now()+60000;
            while(epoch===session){
                const codes=await reader.detect(video);
                if(epoch!==session)return;
                const token=codes.find(r=>/^[0-9a-f]{32}$/.test(r.rawValue))?.rawValue;
                if(token)return find({token});
                if(Date.now()>=until){stop();notice.textContent='Quá thời gian quét. Hãy thử lại hoặc nhập mã đơn.';return;}
                await new Promise(resolve=>setTimeout(resolve,220));
            }
        }catch{
            if(epoch!==session)return;
            stop();notice.textContent='Camera không khả dụng. Nhập mã BK hoặc HS trên đơn của khách.';input.focus();
        }
    };
    document.addEventListener('visibilitychange',()=>{if(document.hidden)stop();});
    el('panel').addEventListener('toggle',()=>{if(!el('panel').open)stop();});
    window.addEventListener('pagehide',stop);
}
