"""Regression checks on the disposable five-room demo, after the presentation scenarios."""
from playwright.sync_api import sync_playwright, expect
from audit_internship_flow import BASE, login, navigate


def check_arrival(browser):
    first, second = login(browser, 'admin', 1440), login(browser, 'admin', 390)
    csrf = first.request.get(BASE+'/api/auth/csrf').json()
    created = first.request.post(BASE+'/api/bookings', headers={csrf['headerName']:csrf['token']},
        data={'roomId':2, 'customerId':1, 'billingUnit':'Hour', 'startMode':'Now', 'durationMinutes':120})
    assert created.ok, created.text()
    booking = created.json()['bookingId']
    arrival = f'/api/bookings/{booking}/arrival'
    navigate(second, f'operations.html?arrival={booking}')
    panel = second.locator('#operations-desk')
    count = panel.get_by_label('Số người ở', exact=True)
    def save(status):
        panel.get_by_label('Tôi đã đối chiếu hồ sơ với khách').check()
        with second.expect_response(lambda r:r.url.endswith(arrival) and r.request.method=='POST') as result:
            panel.get_by_role('button', name='Lưu xác nhận người ở').click()
        assert result.value.status == status, result.value.text()

    count.fill('1')
    save(200)
    expect(panel.get_by_text('Hồ sơ người ở: Đã đối chiếu')).to_contain_text('An · DEMO')
    navigate(first, 'checkin.html')
    checkin_button = first.get_by_role('button', name=f'Nhận phòng BK{booking}', exact=True)
    checkin_button.click()
    expect(first.locator('#checkin-info')).to_contain_text('An · DEMO')
    search = panel.get_by_label('Tìm người ở theo tên hoặc điện thoại')
    with second.expect_response(lambda r:'/api/customers/lookup?q=0900000002' in r.url) as found:
        search.fill('0900000002')
    matches = found.value.json()['customers']
    assert len(matches)==1 and set(matches[0])=={'customerId','fullName','phone'}
    panel.get_by_label('Hồ sơ người thực sự lưu trú').select_option('2')
    count.fill('3')
    reason = panel.get_by_label('Lý do sửa số người ở')
    reason.fill('Đối chiếu lại số khách tại quầy')
    save(409)
    count.fill('2')
    save(200)
    expect(panel.get_by_text('Hồ sơ người ở: Đã đối chiếu')).to_contain_text('Bình · DEMO')
    def checkin(status):
        with first.expect_response(lambda r:r.url.endswith(f'/api/checkin/{booking}') and r.request.method=='PUT') as response:
            first.locator('#checkin-confirm-btn').click()
        assert response.value.status==status, response.value.text()
    checkin(409)
    expect(first.locator('#checkin-status')).to_contain_text('thay đổi')
    first.locator('#checkin-close-btn').click()
    checkin_button.click()
    expect(first.locator('#checkin-info')).to_contain_text('Bình · DEMO')
    checkin(200)
    expect(first.locator('#checkin-success-message')).to_contain_text('Bình · DEMO')
    navigate(second, f'operations.html?arrival={booking}')
    expect(panel.get_by_text('Hồ sơ người ở: Đã đối chiếu')).to_contain_text('admin · DEMO')
    data = first.request.get(BASE+arrival).json()
    assert data['verified'] and data['guests']==2 and data['verification']['guestCountReason']=='Đối chiếu lại số khách tại quầy'
    print('PASS two desks, stale check-in rejected, corrected count and verified occupant preserved', flush=True)
    return first, booking


def check_service(page, booking):
    path = BASE+f'/api/bookings/{booking}/services'
    keys, lines = [], []
    def lose_response(route):
        committed = route.fetch()
        assert committed.ok, committed.text()
        keys.append(route.request.headers['idempotency-key'])
        lines.append(committed.json()['bookingServiceId'])
        route.abort('connectionreset')

    navigate(page, f'checkout.html?bookingId={booking}')
    page.route(path, lose_response)
    page.locator('#add-service-btn').click()
    page.locator('#service-select').select_option('1')
    page.locator('#service-save-btn').click()
    expect(page.locator('#checkout-status')).to_contain_text('Đã tải lại bảng kê')
    assert len(lines)==1, lines
    expect(page.locator('#add-service-btn')).to_have_text('Kiểm tra lần thêm dịch vụ trước')
    page.unroute(path, lose_response)
    page.reload()
    for retry in (True,False):
        page.locator('#add-service-btn').click()
        if retry:
            expect(page.locator('#service-select')).to_be_disabled()
        else:
            page.locator('#service-select').select_option('1')
        with page.expect_response(lambda r:r.url==path and r.request.method=='POST') as response:
            page.locator('#service-save-btn').click()
        assert response.value.ok, response.value.text()
        keys.append(response.value.request.headers['idempotency-key'])
        lines.append(response.value.json()['bookingServiceId'])
        total = page.request.get(BASE+f'/api/checkout/preview/{booking}').json()['serviceTotal']
        assert total == (30000 if retry else 60000), total
        expect(page.locator('#add-service-btn')).to_be_enabled()
    assert keys[0]==keys[1]!=keys[2] and lines[0]==lines[1]!=lines[2], (keys,lines)
    print('PASS lost response and reload retain one 30,000 line; a separate order adds a second',flush=True)


if __name__=='__main__':
    with sync_playwright() as playwright:
        browser=playwright.chromium.launch(channel='chrome',headless=True)
        page, booking=check_arrival(browser)
        check_service(page, booking)
        browser.close()
