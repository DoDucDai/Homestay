import datetime as dt
import importlib.util
import io
import json
from pathlib import Path
import unittest
from urllib.parse import parse_qs, urlsplit
from unittest.mock import Mock, patch

spec = importlib.util.spec_from_file_location('mochi_public', Path(__file__).resolve().parents[1] / 'app/server.py')
mochi = importlib.util.module_from_spec(spec)
spec.loader.exec_module(mochi)

NOW = dt.datetime(2031, 1, 15, 10, 0, tzinfo=mochi.VN_TIME)
ROOM = {'roomId': 7, 'roomCode': 'GS-A', 'roomName': 'Phòng thử', 'propertyName': 'Cơ sở A',
        'estimatedRoomTotal': 325000, 'secret': 'private', 'bookingId': 15}
TERMS = {**mochi.BOOKING_TERMS, 'version': 'qa-version'}


class PublicChatTest(unittest.TestCase):
    def test_vietnamese_intents(self):
        groups = {
            'search': ['Tìm phòng trống cho tôi', 'phong cho 2 nguoi', 'Mai 14h–17h, 2 người, dưới 400k',
                       'Nhận ngay ở hai tiếng', 'Thu bay co phong khong?', 'Muốn nghỉ qua đêm', 'Mai tầm 2 giờ'],
            'booking_help': ['Đặt phòng như thế nào?', 'cach dat phong', 'Đặt phòng ở đâu?'],
            'deposit': ['Khi nào cần thanh toán giữ chỗ?', 'co phai dat coc khong?', 'Chuyển khoản lúc nào?'],
            'cancellation': ['Hủy đặt phòng được không?', 'duoc hoan tien khong?', 'Điều kiện hoàn cọc'],
            'noShow': ['Đến muộn có sao không?', 'khong den thi sao', 'Tới trễ mất phòng không?'],
            'arrival': ['Cần CCCD không?', 'gio nhan phong', 'Có cần mang hộ chiếu?'],
            'my_booking': ['Đơn của tôi ở đâu?', 'Kiểm tra mã đặt phòng', 'booking BK25 đang thế nào?'],
            'support': ['Tôi cần hỗ trợ', 'lien he bang cach nao', 'Số điện thoại lễ tân'],
            'services': ['Cách thêm dịch vụ', 'Đặt dịch vụ như thế nào?'],
            'unknown': ['Kể chuyện vui', 'Bạn dự đoán thời tiết đi'],
        }
        self.assertEqual(sum(map(len, groups.values())), 32)
        for intent, messages in groups.items():
            for message in messages:
                with self.subTest(message=message):
                    self.assertEqual(mochi.public_intent(mochi.plain_vietnamese(message)), intent)

    def test_local_faq_fetches_official_policy_and_asks_for_ownership_for_private_data(self):
        lookup = Mock(return_value=TERMS)
        with patch.dict(mochi.os.environ, {'OPENROUTER_API_KEY': ''}), patch.object(mochi, 'answer') as model:
            result = mochi.public_chat({'message': 'hủy đặt phòng'}, lookup, NOW)
            self.assertEqual(result['answer'], TERMS['cancellation'])
            self.assertEqual(result['sources'][0]['version'], 'qa-version')
            lookup.assert_called_once_with('/public/rooms/booking-terms')
            lookup.reset_mock()
            result = mochi.public_chat({'message': 'Mã đơn của tôi là gì?'}, lookup, NOW)
            self.assertEqual(result['links'], [mochi.MY_BOOKING_LINK])
            self.assertNotIn('roomId', result)
            lookup.assert_not_called()
            model.assert_not_called()

    def test_exact_room_identifier_is_sent_to_the_backend(self):
        lookup = Mock(return_value={'success': True, 'rooms': [ROOM]})
        reply = mochi.public_chat({'message': 'DEMO-P101 ngày mai qua đêm'}, lookup, NOW)
        query = parse_qs(urlsplit(lookup.call_args.args[0]).query)
        self.assertEqual(query['roomCode'], ['demo-p101'])
        self.assertEqual(reply['filters']['roomCode'], 'demo-p101')
        lookup.reset_mock()
        clarification = mochi.public_chat({'message': 'P101'}, lookup, NOW)
        self.assertEqual(clarification['filters']['roomCode'], 'p101')
        self.assertTrue(clarification['needsFilters'])
        lookup.assert_not_called()

    def test_ambiguous_hour_preserves_constraints_without_searching(self):
        lookup = Mock()
        result = mochi.public_chat({'message': 'Mai tầm 2 giờ, 2 người, dưới 400k'}, lookup, NOW)
        self.assertTrue(result['needsFilters'])
        self.assertIn('sáng hay chiều', result['answer'])
        self.assertEqual(result['filters'], {'billingUnit': 'Hour', 'checkinDate': '2031-01-16', 'guests': '2', 'maxTotal': '400000', 'includeSuggestions': 'false'})
        lookup.assert_not_called()
        lookup.return_value = {'success': True, 'rooms': [ROOM]}
        reply = mochi.public_chat({'message': '14h đến 17h', 'filters': result['filters']}, lookup, NOW)
        self.assertEqual(reply['filters']['checkoutAt'], '2031-01-16T17:00:00+07:00')

    def test_night_hour_receiving_now_and_crossing_midnight(self):
        for message, expected in (
            ('Phòng qua đêm ngày mai, 2 người', {'billingUnit': 'Night', 'checkinDate': '2031-01-16', 'checkoutDate': '2031-01-17', 'guests': '2'}),
            ('Mai 23h–01:00, 2 người, dưới 400k', {'billingUnit': 'Hour', 'checkinAt': '2031-01-16T23:00:00+07:00', 'checkoutAt': '2031-01-17T01:00:00+07:00', 'maxTotal': '400000'}),
            ('Hom nay luc 14h, o hai tieng', {'billingUnit': 'Hour', 'checkinAt': '2031-01-15T14:00:00+07:00', 'checkoutAt': '2031-01-15T16:00:00+07:00'}),
            ('Cần phòng nhận ngay ở hai tiếng', {'startMode': 'Now', 'billingUnit': 'Hour', 'durationMinutes': '120'}),
        ):
            with self.subTest(message=message):
                lookup = Mock(return_value={'success': True, 'rooms': [ROOM], 'checkedAt': NOW.isoformat()})
                reply = mochi.public_chat({'message': message}, lookup, NOW)
                url = urlsplit(lookup.call_args.args[0])
                self.assertEqual(url.path, '/public/rooms/search')
                query = parse_qs(url.query)
                for key, value in expected.items():
                    self.assertEqual(query[key], [value])
                self.assertEqual(reply['rooms'][0]['estimatedRoomTotal'], 325000)
                self.assertNotIn('secret', reply['rooms'][0])
                self.assertNotIn('bookingId', reply['rooms'][0])

    def test_explicit_filters_and_messaging_on_alternatives_failure(self):
        form = {'billingUnit': 'Night', 'checkinDate': '2031-01-17', 'checkoutDate': '2031-01-18', 'guests': '3',
                'maxTotal': '400000', 'propertyId': '42', 'amenities': 'wifi', 'userId': '1', 'role': 'admin'}
        option = {'room': ROOM, 'filters': {'billingUnit': 'Night', 'checkinDate': '2031-01-18', 'checkoutDate': '2031-01-19'}, 'shiftMinutes': 1440}
        lookup = Mock(side_effect=[{'success': True, 'rooms': []}, {'success': True, 'alternatives': [option]}])
        body = {'message': 'Tìm phòng theo bộ lọc', 'filters': form}
        reply = mochi.public_chat(body, lookup, NOW)
        self.assertEqual(reply['alternatives'][0]['shiftMinutes'], 1440)
        self.assertTrue(reply['canWatch'])
        self.assertNotIn('secret', reply['alternatives'][0]['room'])
        for call in lookup.call_args_list:
            url = call.args[0]
            self.assertIn('propertyId=42', url)
            self.assertIn('amenities=wifi', url)
            self.assertNotIn('userId', url)
            self.assertNotIn('role', url)
        lookup.side_effect = [{'success': True, 'rooms': []}, mochi.Problem(503, 'offline')]
        reply = mochi.public_chat(body, lookup, NOW)
        self.assertIn('Chưa kiểm tra được lịch gần nhất', reply['answer'])
        lookup.side_effect = mochi.Problem(503, 'offline')
        with self.assertRaises(mochi.Problem) as error:
            mochi.public_chat(body, lookup, NOW)
        self.assertEqual(error.exception.status, 503)

    def test_compare_exact_codes_budget_amenities_and_privacy(self):
        def lookup(url):
            params = parse_qs(urlsplit(url).query)
            self.assertEqual(params['guests'], ['2'])
            self.assertEqual(params['amenities'], ['wifi,balcony'])
            self.assertEqual(params['maxTotal'], ['1200000'])
            self.assertEqual(params['checkoutDate'], ['2031-02-02'])
            first = params['roomCode'] == ['p101']
            return {'success': True, 'rooms': [{**ROOM, 'roomId': 1 if first else 2,
                'roomCode': 'P101' if first else 'P102', 'estimatedRoomTotal': 900000 if first else 1000000,
                'availability': {'available': True, 'private': 'hidden'},
                'facts': {'verified': True, 'maxGuests': 3, 'amenities': ['wifi','balcony'], 'evidenceNote': 'hidden'}}]}
        result = mochi.public_chat({'message': 'So sánh P101 và P102 cho 2 người, 1/2 đến 2/2, dưới 1.200.000đ, wifi, ban công'}, lookup, NOW)
        self.assertEqual(len(result['rooms']), 2)
        self.assertIn('100.000 đ', result['rooms'][1]['reasons'][0])
        self.assertEqual(result['rooms'][0]['features'], ['Wi-Fi','Ban công'])
        self.assertNotIn('hidden', str(result))
        self.assertNotIn('secret', str(result))

    def test_compare_catalog_numbers_across_messages(self):
        lookup = Mock()
        first = mochi.public_chat({'message':'So sánh phòng 101, 102 và 103 cho 2 người'}, lookup, NOW)
        self.assertTrue(first['needsFilters'])
        lookup.assert_not_called()
        lookup.return_value = {'success':True, 'rooms':[]}
        result = mochi.public_chat({'message':'ngày mai qua đêm','filters':first['filters']}, lookup, NOW)
        codes = [parse_qs(urlsplit(call.args[0]).query)['roomCode'][0] for call in lookup.call_args_list]
        self.assertEqual(codes,['room 101','room 102','room 103'])
        events=[parse_qs(urlsplit(call.args[0]).query)['eventId'][0] for call in lookup.call_args_list]
        self.assertEqual(len(set(events)),1)
        self.assertTrue(result['canWatch'])

    def test_compare_limit_and_missing_calendar_do_not_query(self):
        lookup = Mock()
        result = mochi.public_chat({'message':'so sanh P101 P102 P103 P104 mai qua dem'}, lookup, NOW)
        self.assertIn('tối đa 3', result['answer'])
        partial = mochi.public_chat({'message':'goi y phong co may chieu cho 3 nguoi duoi 1,5 trieu'}, lookup, NOW)
        self.assertTrue(partial['needsFilters'])
        lookup.assert_not_called()
        lookup.return_value = {'success': True, 'rooms': [ROOM]}
        result = mochi.public_chat({'message':'ngay mai qua dem','filters':partial['filters']}, lookup, NOW)
        self.assertEqual(result['filters']['maxTotal'],'1500000')
        self.assertEqual(result['filters']['amenities'],'projector')
        self.assertEqual(result['filters']['guests'],'3')

    def test_holiday_price_is_taken_from_backend_even_with_a_cheaper_base_price(self):
        lookup = Mock(return_value={'success': True, 'rooms': [{**ROOM,'price':100000,'estimatedRoomTotal':1800000}]})
        result = mochi.public_chat({'message':'Phòng ngày lễ 30/4 đến 1/5 cho 2 người, dưới 2 triệu'},lookup,NOW)
        query = parse_qs(urlsplit(lookup.call_args.args[0]).query)
        self.assertEqual(query['checkinDate'],['2031-04-30'])
        self.assertEqual(query['checkoutDate'],['2031-05-01'])
        self.assertEqual(result['rooms'][0]['estimatedRoomTotal'],1800000)
        self.assertIn('200.000 đ',result['rooms'][0]['reasons'][0])

    def test_unavailable_or_unpriced_rooms_never_recommended(self):
        for patch in [{'estimatedRoomTotal':None}, {'availability':{'available':False}}]:
            with self.assertRaises(mochi.Problem):
                mochi.public_chat({'message':'mai qua dem'}, Mock(return_value={'success':True,'rooms':[{**ROOM, **patch}]}), NOW)

    def test_public_handler_without_login_csrf_cookie_or_model_key(self):
        handler = object.__new__(mochi.Handler)
        body = json.dumps({'message': 'Đặt phòng như thế nào?'}).encode()
        handler.command, handler.path = 'POST', '/public-chat'
        handler.headers = {'Content-Length': str(len(body))}
        handler.rfile = io.BytesIO(body)
        with patch.object(handler, 'backend') as private_api, patch.object(mochi, 'answer') as model:
            self.assertEqual(handler.handle_api()['intent'], 'booking_help')
            private_api.assert_not_called()
            model.assert_not_called()


if __name__ == '__main__':
    unittest.main()
