# Ly Ly Voice — giai đoạn 1

Hệ chat voice AI tại nhà trên Samsung Galaxy M21 (Android 12):

- Nghe gọi **“Ly Ly”** hoặc **“Ly Ly ơi”** ngay trên máy bằng Vosk tiếng Việt (offline, màn hình tắt vẫn nghe,
  dịch vụ nền + thông báo thường trực).
- Khi được gọi: app xin **token tạm thời dùng một lần** từ đầu mối Vercel, rồi nối thẳng
  WebSocket tới **Gemini Live** (`gemini-4-live`, PCM 16 kHz vào / 24 kHz ra) trò chuyện
  hai chiều tiếng Việt, persona Ly Ly xưng em gọi anh.
- **Nhắc lịch bằng giọng nói** đúng giờ (báo thức chính xác, lịch lưu SQLite trên máy,
  mất mạng vẫn nhắc), xác nhận hai chiều “biết rồi” / “hoãn năm phút”, không phản hồi thì
  nhắc lại tối đa 3 lần, ghi **nhật ký nhắc** local.
- Trong phiên trò chuyện, Ly Ly đặt/xem/xóa lịch nhắc và tra nhật ký bằng giọng nói
  (function calling chạy ngay trên máy).

## Cấu trúc

- `android/` — mã nguồn app (Java, Gradle; build thường ở máy có Android Studio/Gradle).
- `build-apk.sh` — build APK thủ công bằng aapt2 + javac + d8 (máy này không chạy được
  Gradle daemon nên dùng đường này; kết quả `build/LyLyVoice-<phiên-bản>.apk`).
- `vercel/` — đầu mối cấp token: `api/token.js`, `api/health.js`, `index.html`.
- `toolchain/`, `downloads/` — JDK 17, Android SDK 34, Gradle, model Vosk (không cần giữ
  nếu chỉ cài APK).

## Khuôn mặt Ly Ly (mẫu số 2 anh đã chọn 12/12/2026)

Chibi tóc bob hồng pastel vẽ vector ngay trong app (`FaceView`): màn hình tự sáng khi
được gọi tên hoặc đến giờ nhắc, biểu cảm theo trạng thái (đang nghe có vòng sóng,
đang nghĩ có ba chấm + mắt nhìn lên, đang nói miệng mở theo biên độ tiếng Gemini phát ra,
nhắc lịch có chuông + nảy vui, miệng mô phỏng theo giọng đọc nhắc), chớp mắt và đung đưa nhẹ.
Xong việc khoảng 6 giây màn hình tự đóng về tối để tránh lưu ảnh AMOLED. Chạm vào mặt để mở trang cài đặt.

## Bảo mật

- Khóa Gemini thật chỉ nằm trong biến môi trường Vercel (`GEMINI_API_KEY`), không xuống app.
- Token cấp ra dùng một lần, mở phiên trong 2 phút, phiên tối đa 30 phút, và bị khóa cứng
  model + persona + công cụ lịch nhắc ngay trong token.
- App phải gửi mật khẩu ghép nối `DEVICE_SECRET` (anh tự đặt, giống nhau ở Vercel và trong app)
  mới xin được token — người lạ biết địa chỉ cũng không dùng chùa hạn mức được.

## Giọng Live

- `GEMINI_LIVE_LANGUAGE` (không bắt buộc, mặc định `vi-VN`) là mã BCP-47 gửi trong
  `speechConfig.languageCode`. Trên `gemini-4-live` / `gemini-3.8-live`, thiếu mã này thì
  giọng dựng sẵn bị accent en-US và đè hướng dẫn giọng trong prompt. Model `gemini-2.5` và
  `gemini-2.0` tự nhận ngôn ngữ và không nhận `languageCode`, nên khi `GEMINI_LIVE_MODEL`
  thuộc hai dòng đó server bỏ trường này.
- `GEMINI_LIVE_MODEL` mặc định `gemini-4-live`. `GEMINI_LIVE_VOICE` mặc định `Callirrhoe`
  khi app không gửi giọng trong 10 giọng nữ.

## Việc anh cần làm

1. Tạo khóa Gemini riêng: vào Google AI Studio → Get API key → Create API key.
2. Đưa thư mục `vercel/` lên Vercel thành project (ví dụ tên `ly-ly-voice`), rồi trong
   Settings → Environment Variables đặt `GEMINI_API_KEY` (khóa vừa tạo) và `DEVICE_SECRET`
   (mật khẩu ghép nối anh tự nghĩ), áp dụng cho Production, rồi Redeploy.
   Tuỳ chọn: `GEMINI_LIVE_LANGUAGE` (mặc định `vi-VN`) để giọng nói đúng accent tiếng Việt.
3. Cài APK mới lên M21. Để cập nhật mà giữ dữ liệu, phải ký APK bằng cùng khóa
   với bản đang cài; không gỡ bản cũ để vượt lỗi chữ ký.
4. Mở app: địa chỉ mặc định là `https://ly-ly-voice.vercel.app`, vẫn dùng địa chỉ riêng nếu
   anh đã lưu. Nhập mật khẩu ghép nối → Lưu cấu hình.
5. Bấm lần lượt 3 nút cấp quyền: micro; không tối ưu pin; báo thức chính xác.
   Trên Samsung nên vào thêm Cài đặt → Pin → Giới hạn sử dụng nền → không bao giờ
   đưa Ly Ly Voice vào danh sách ngủ.
6. Bấm “Bật nghe gọi tên”, tắt màn hình, gọi “Ly Ly” hoặc “Ly Ly ơi”.
7. Thử đặt nhắc: thêm trong app sau 2 phút, hoặc gọi Ly Ly nói
   “đặt nhắc 2 phút nữa uống nước”. Đến giờ máy đọc nhắc, anh đáp “biết rồi”
   hoặc “hoãn năm phút”.

## Lưu ý đã biết

- Chưa test trên M21 thật: độ nhạy nghe “Ly Ly ơi” (model có thể nghe thành ly ly / li li / lý lý),
  giọng đọc tiếng Việt của máy (cần gói giọng vi-VN trong Cài đặt → Chuyển văn bản thành giọng nói),
  và việc Samsung có giết dịch vụ nền sau nhiều giờ hay không — cần anh cài thử và báo lại.
- Gói miễn phí AI Studio có trần token/phút và Google có thể dùng nội dung để cải tiến
  sản phẩm: không nói chuyện nhạy cảm/nội bộ qua máy này.
- Gọi “Ly Ly” hoặc “Ly Ly ơi” để mở phiên. Trong phiên có thể nói tiếp
  mà không cần gọi lại. Khi phiên đóng, Vosk chỉ dò tên trên máy và không
  chuyển âm thanh chờ lên Gemini.
- Sau 3 phút không có lời nói được nhận diện, app đóng phiên Gemini. Tiếng
  động, câu trả lời thông thường của Ly Ly và tự nối mạng không tự gia hạn
  đồng hồ. Ngoại lệ duy nhất là truyện dài do người nghe yêu cầu: tự nối
  những đoạn còn dang dở, giữ cùng mạch truyện, tối đa 15 phút cho một lượt kể.
  Khi truyện kết thúc/ngắt, phiên trở về cổng chờ thông thường (nếu đã quá
  3 phút, dành tối đa 20 giây để nghe phản hồi). Không tự nối truyện khi
  người nghe đổi đề tài, gọi tên để ngắt hoặc nói dừng; chỉ tiếp tục khi
  người nghe yêu cầu rõ. Không lặp truyện cũ trừ khi được yêu cầu.
- Trong phiên, nói “Ly Ly im lặng” hoặc “Ly Ly giữ trật tự” để dừng phát và
  trở về chờ tên, không cần chờ Ly Ly nói hết. “Dừng kể” chỉ dừng câu chuyện.

## Lịch nhắc quản lý tập trung trên Vercel (12/12/2026)

Anh không cần vào app đặt lịch và không cần cài lại app khi đổi lịch.
Cứ dặn Bei Bei (ví dụ "nhắc đưa Kem đi học 7h20 mỗi ngày"), Bei Bei sửa
`vercel/api/_reminders-data.js` rồi deploy; máy M21 tự đồng bộ qua
`GET /api/reminders` (kèm mật khẩu ghép nối) mỗi 15 phút và đặt báo thức local,
mất mạng vẫn nhắc đúng giờ. Trong app chỉ còn danh sách lịch xem cho biết.

## Kiểm tra hội thoại sau sửa lỗi

- Gọi “Ly Ly”, đợi nghe hết “Dạ”, rồi nói ngay “Hãy nói chào anh” (không cần gọi lại).
  Cửa sổ chờ bắt đầu sau khi phát hết lời đáp. Thử thêm câu “Ly Ly, hãy nói chào anh”
  liền một mạch; lặp lại ở khoảng cách 20 cm bằng giọng tự nhiên.
- Gọi “Ly Ly ơi, mai trời thế nào?” liền một mạch trên Wi‑Fi và thử lại khi kết nối chậm.
  App giữ tối đa 3 giây PCM trong RAM trong khi nối, ưu tiên phần đầu câu;
  nếu nhận được tiếng nói lúc đó, app gửi đoạn này trước khi mở luồng mic trực tiếp.
- Khi Ly Ly đang kể, chen “Ly Ly ơi, cho anh hỏi” hoặc “đừng dừng”. Chen lời sẽ nhường
  lượt nói, không bị hiểu thành kết thúc phiên. Thử “dừng kể nhé”, “thôi nhé, kể tiếp đi”
  và “tạm biệt” riêng để phân biệt dừng kể, kể tiếp và kết thúc phiên.
- Thử ở hai mức âm lượng trên loa M21 và Bluetooth, có và không có TV. Ngưỡng mặc định
  vẫn giữ với tuyến chưa hiệu chuẩn hoặc vọng lớn. Chỉ dùng ngưỡng nhạy hơn khi bộ khử vọng
  của loa máy đang bật và đã quan sát được nền vọng thấp; kiểm tra cả ngắt hụt lẫn tự ngắt do tiếng loa.
- Chờ nhắc lịch và xác nhận “biết rồi” hoặc “hoãn năm phút” để kiểm tra đường Vosk offline
  vẫn hoạt động. Các phép đo độ trễ và tiếng vọng cần chạy trên máy thật.

## Kiểm tra nút và độ ổn định trên M21 (2.4.5)

| Thử trên máy thật | Kết quả cần thấy |
| --- | --- |
| Mở app khi đã dừng | “Đã dừng nghe”; nút Dừng nghe bị khóa. Bật nghe chỉ hiện đã chờ gọi tên sau khi micro mở thành công. |
| Từ chối quyền micro, hoặc thử khi micro bị ứng dụng khác giữ | App báo lỗi hoặc quyền còn thiếu, không báo “đang nghe” giả. |
| Bật rồi dừng ngay khi đang nạp Vosk; lặp lại 10 lần | Không văng/treo; nạp xong muộn không bật lại mic. Kiểm tra cả nút Dừng nghe trên thông báo. |
| Bấm Nói chuyện hai lần nhanh; hủy ngay khi đang kết nối | Không mở hai phiên, nhãn lúc kết nối là Hủy kết nối, hủy xong chờ gọi tên. |
| Ngắt Wi-Fi trong lúc nói | Trạng thái kết nối lại có thể hủy; không treo nút hoặc tự mở thêm lượt mic. |
| Kết thúc nói chuyện; sau đó Dừng nghe | Kết thúc chỉ đóng phiên, còn Dừng nghe tắt mic nền; gọi lại chỉ có tác dụng khi đã bật nghe. |
| Chọn giọng, chọn mic đang cắm và thử chọn mic đã rút | Dấu chọn là cấu hình đã lưu, không tải lại màn hình; dòng “Micro đang dùng” báo thiết bị thực tế hoặc chưa xác nhận. Giọng dùng từ lần kết nối mới. |
| Để chuông nhắc reo sau khi đã dừng nghe | Nhắc vẫn hoạt động; khi hiện nút Biết rồi/Hoãn 5 phút, bấm hai lần chỉ xử lý một lần. Kết thúc nhắc không bật lại nghe nền. |
| Chờ hết tiếng “Dạ”, nói “Hãy nói chào anh” thử ở khoảng 20 cm | Ly Ly nghe câu tiếp theo; giữa các lượt vẫn cần gọi tên; không chen vào tiếng nói chuyện xung quanh. |

Nếu vẫn văng, ghi lại phiên bản APK, bước thao tác và phần đầu stack lỗi Android (loại
exception, dòng đầu trong `com.beibei.voice`), không kèm câu thoại, mật khẩu hoặc dữ liệu nhắc lịch.
