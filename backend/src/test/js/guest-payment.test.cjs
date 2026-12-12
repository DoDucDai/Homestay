const {test}=require('node:test');
const assert=require('node:assert/strict');
const fs=require('node:fs'),vm=require('node:vm'),path=require('node:path');
const {env,root}=require('./frontend-test-env.cjs');

const pending={bookingStatus:'PendingPayment',simulatorEnabled:true,credit:0,balanceDue:180000,
    total:180000,voucherCode:'WELCOME',discountAmount:20000,intents:[],entries:[]};
const paid={...pending,bookingStatus:'Confirmed',simulated:true,received:180000,balanceDue:0,
    entries:[{kind:'Receipt',method:'Simulator',entryId:91}]};

async function checkout(initial=pending,role='customer'){
    const e=env('explore'),field=id=>e.el('guest-payment-'+id);
    const state={ledger:initial,reads:[],writes:[],field};
    for(const name of ['content','status'])field(name).classList.toggle=()=>{};
    e.context.window.location.search='?booking=7&view=payment';
    e.context.checkLogin=async()=>({userId:3,role});
    e.context.bookingTime=(_,key)=>key;
    e.context.apiGet=async route=>{
        state.reads.push(route);
        if(route==='/guest/bookings/7')return {bookingId:7,reference:'BK7',roomName:'R7',propertyName:'Cơ sở A'};
        assert.equal(route,'/guest/bookings/7/ledger');
        return state.ledger;
    };
    e.context.apiPost=async(route,body,key)=>{
        state.writes.push({route,body,key});
        return state.post(route);
    };
    vm.runInContext(fs.readFileSync(path.join(root,'guest-payment.js'),'utf8'),e.context);
    await new Promise(resolve=>setImmediate(resolve));
    assert.equal(state.writes.length,0);
    assert.equal(state.reads.length,2);
    return state;
}

test('opening payment is read-only and a double click creates one intent, with receipt after a lost response',async()=>{
    const state=await checkout();
    const {field,writes}=state;
    assert.equal(field('confirm').hidden,false);
    assert.match(field('details').textContent,/WELCOME/);
    let finish;
    state.post=async route=>{
        if(route.endsWith('/payment-intents'))return new Promise(resolve=>{finish=resolve;});
        state.ledger=paid;
        throw Error('Lost response');
    };
    const first=field('confirm').events.click();
    await field('confirm').events.click();
    assert.equal(writes.length,1);
    assert.equal(writes[0].key,'homestay-demo-7-180000-new');
    assert.equal(writes[0].body.expectedTotal,180000);
    assert.equal(field('confirm').disabled,true);
    finish({intentId:'intent1'});
    await first;
    assert.deepEqual(writes.map(w=>w.route),['/guest/bookings/7/payment-intents','/simulator/bookings/7/intents/intent1']);
    assert.equal(state.reads.length,4);
    assert.equal(field('confirm').hidden,true);
    assert.equal(field('title').textContent,'Đặt phòng thành công');
    assert.equal(field('receipt').href,'documents.html?entry=91');
    await field('retry').events.click();
    await field('confirm').events.click();
    assert.equal(writes.length,2);
});

test('existing matching intent is reused, terminal and disputed ledgers cannot create another charge',async()=>{
    const intent={intentId:'old',method:'Simulator',status:'Pending',amount:180000};
    const existing=await checkout({...pending,intents:[intent]});
    existing.post=()=>paid;
    await existing.field('confirm').events.click();
    assert.deepEqual(existing.writes.map(w=>w.route),['/simulator/bookings/7/intents/old']);
    for(const [change,role] of [[{bookingStatus:'Expired'}],[{bookingStatus:'Cancelled'}],[{credit:1}],
        [{intents:[{...intent,status:'Review'}]}],[{simulatorEnabled:false}],[{},'admin'],[{},'receptionist']]){
        const state=await checkout({...pending,...change},role);
        assert.equal(state.field('confirm').hidden,true);
        await state.field('confirm').events.click();
        assert.equal(state.writes.length,0);
    }
});
