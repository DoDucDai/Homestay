const assert=require('node:assert/strict');
const vm=require('node:vm');
const {env}=require('./frontend-test-env.cjs');

(async()=>{
    const reader=env('arrival-code');
    const {context:c,el}=reader;
    // A version 2-L mask 0 matrix cross-checked against an independent QR implementation.
    const token='0123456789abcdef0123456789abcdef',grid=c.arrivalMatrix(token);
    assert.equal(require('crypto').createHash('sha256').update(grid.flat().join('')).digest('hex'),
        'bcc2db9ea1ce62318fe14ad4dc509a1f8072d125d6d66de1052a0abe80a94fe0');
    assert.throws(()=>c.arrivalMatrix('BK123'));
    let opened=0;
    c.showFrontDesk=b=>opened=b.bookingId;
    c.apiPost=async(path,data)=>{
        assert.equal(path,'/desk/arrival-lookup');
        assert.equal(data.reference,'BK52');
        return {bookingId:52};
    };
    c.initArrivalReader({role:'receptionist'});
    await el('arrival-start').onclick();
    assert.match(el('arrival-notice').textContent,/Camera không khả dụng/);
    el('arrival-input').value='BK52';
    el('arrival-form').onsubmit({preventDefault(){}});
    await new Promise(resolve=>setImmediate(resolve));
    assert.equal(opened,52);
    assert.equal(el('arrival-find').disabled,false);

    const e=env('performance'),api=vm.runInContext('PerformanceReport',e.context);
    const read=id=>e.el('performance-'+id);
    assert.equal(api.ratio(2,0),'—');
    assert.equal(api.ratio(4,8),'50%');
    e.context.validReportYear=Number;
    e.el('stat-year').value='2031';
    e.el('stat-month').value='1';
    const real={received:'200000',refunded:'10000',net:'190000',completed:'180000',reductions:'0',expenses:'70000',result:'110000'};
    const demo={...real,net:'400000',completed:'400000'};
    const events={searches:8,quotes:4,holds:3,paid:2,demoPaid:1,unscoped:3};
    const expenses=[{expenseId:6,amount:70000,category:'Cleaning',propertyName:'A',expenseDate:'2031-01-14',note:'Vệ sinh',createdBy:'test',revision:1}];
    e.context.apiGet=async path=>path.includes('performance')?{real,demo,expenses,events}:[{propertyId:1,propertyName:'A'}];
    await api.load();
    assert.equal(read('export').disabled,false);
    assert.match(read('summary').textContent,/110.000/);
    assert.match(read('summary').textContent,/400.000/);
    assert.match(read('list').textContent,/Vệ sinh/);
    let csv;
    e.context.downloadCsv=(name,cols,rows)=>csv=e.context.makeCsv(cols,rows);
    read('export').onclick();
    assert.match(csv,/110000/);assert.match(csv,/Vệ sinh/);
    api.invalidate();
    assert.equal(read('export').disabled,true);
    assert.equal(read('list').children.length,0);
    console.log('PASS QR, manual arrival, monthly results, expense detail and CSV');
})().catch(error=>{console.error(error);process.exitCode=1;});
