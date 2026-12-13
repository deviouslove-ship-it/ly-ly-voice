// Lịch nhắc tập trung của Ly Ly. Anh dặn Bei Bei, Bei Bei sửa file này rồi
// deploy Vercel; máy M21 tự đồng bộ mỗi 15 phút, không cần cài lại app.
//
// reminders[]:
//   id       string ổn định, máy dùng làm external id
//   title    nội dung nhắc
//   time     "HH:mm" giờ Việt Nam (Asia/Ho_Chi_Minh), 24 giờ
//   enabled  thiếu thì coi là bật
//   repeat   "daily" lặp mỗi ngày đúng giờ, bỏ qua date.
//            "once", chuỗi khác, hoặc KHÔNG có repeat = một lần.
//   date     "YYYY-MM-DD". Lịch một lần CÓ date thì đặt đúng ngày đó,
//            kể cả khi không có trường repeat — không rơi về hôm nay.
//            Một lần không có date thì lấy hôm nay theo time.
//
// delete_keywords[]: { keyword, expires: "YYYY-MM-DD" }
//   Xóa lịch Vercel (có external id) có tiêu đề chứa từ khóa, còn hạn.
//   Lịch đặt bằng giọng nói không có external id nên không bị xóa.
export default {
  version: 2,
  reminders: [],
  // Chỉ áp lên lịch do file này quản lý (có external id trên máy).
  // Lịch anh đặt bằng giọng nói không bị xóa theo từ khóa.
  delete_keywords: [],
};
