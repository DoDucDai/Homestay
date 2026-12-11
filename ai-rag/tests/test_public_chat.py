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
