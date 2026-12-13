// Lịch nhắc tập trung của Ly Ly. Anh dặn Bei Bei, Bei Bei sửa file này rồi
// deploy Vercel; máy M21 tự đồng bộ mỗi 15 phút, không cần cài lại app.
// Mỗi lịch: { id, title, time: "HH:mm", repeat: "daily" | "once", date: "YYYY-MM-DD" (nếu once), enabled }
// delete_keywords: máy xóa mọi lịch local có tiêu đề chứa từ khóa, tới hạn expires.
export default {
  version: 2,
  reminders: [],
  delete_keywords: [
    { keyword: "Kem", expires: "2026-12-20" },
  ],
};
