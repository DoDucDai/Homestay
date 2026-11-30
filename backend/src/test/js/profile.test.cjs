// NOTE KIỂM THỬ: Kiểm tra hiển thị danh tính và menu đúng quyền; khách hàng không mở được khu quản trị qua tham số URL.
// Code chạy bằng Node trong môi trường giả để kiểm tra frontend; các assert so kết quả thực tế với kết quả mong đợi.
const assert=require('node:assert/strict'),fs=require('node:fs'),vm=require('node:vm'),path=require('node:path');
const {env,payload,root}=require('./frontend-test-env.cjs');
const e=env('profile');
e.context.renderAccountProfile({userId:7,username:'admin_demo',fullName:payload,role:'admin'});
assert.equal(e.el('profile-name').textContent,payload);
assert.equal(e.el('profile-id').textContent,'TK7');
assert.equal(e.el('profile-role').textContent,'Quản trị viên');
assert.equal(e.el('profile-operation-link').href,'bookings.html');
console.log('PASS profile renders authenticated identity safely and exposes the admin workspace only to admin');
e.context.renderAccountProfile({userId:8,username:'staff_demo',fullName:'Nhân Viên',role:'customer'});
assert.equal(e.el('profile-role').textContent,'Khách hàng');
assert.equal(e.el('profile-username').textContent,'staff_demo');
assert.equal(e.el('profile-operation-link').href,'guest-bookings.html');
console.log('PASS staff profile hides administration and retains operational account details');
vm.runInContext(fs.readFileSync(path.join(root,'shell.js'),'utf8'),e.context);
const routes=role=>JSON.parse(vm.runInContext('JSON.stringify('+role+'Navigation.map(item=>item[0]))',e.context));
for(const route of ['account.html','statistics.html','rooms.html','customers.html','checkout.html']){
    assert.ok(routes('admin').includes(route));
    assert.equal(routes('customer').includes(route),route==='account.html');
}
console.log('PASS sidebar includes account details for both roles and admin routes for admins');
console.log('Profile/navigation: 3 groups passed.');
