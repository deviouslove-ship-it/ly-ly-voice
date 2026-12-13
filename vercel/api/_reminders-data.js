// Lịch nhắc tập trung của Ly Ly. Anh dặn Bei Bei, Bei Bei sửa file này rồi
// deploy Vercel; máy M21 tự đồng bộ mỗi 15 phút, không cần cài lại app.
// Mỗi lịch: { id, title, time: "HH:mm", repeat: "daily" | "once", date: "YYYY-MM-DD" (nếu once), enabled }
// delete_keywords: xóa lịch Vercel (có external id) có tiêu đề chứa từ khóa, tới hạn expires.
// Lịch đặt bằng giọng nói không có external id nên không bị xóa.
export default {
  version: 2,
  reminders: [],
  // Chỉ áp lên lịch do file này quản lý (có external id trên máy).
  // Lịch anh đặt bằng giọng nói không bị xóa theo từ khóa.
  delete_keywords: [],
};
