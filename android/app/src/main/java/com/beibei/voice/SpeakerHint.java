package com.beibei.voice;

/**
 * Câu gợi ý giọng gửi vào Gemini Live trước tiếng micro, mỗi lần setupComplete
 * kể cả phiên nối lại. unknown không được viết thành lệnh gọi "anh".
 */
public final class SpeakerHint {
    public static final String LOG_LABEL_NOTE =
            "Nhãn Anh, Chị, Bạn nhỏ hoặc Khách ở đầu mỗi dòng chỉ là cách ghi nhật ký, "
                    + "không phải kết quả đo giọng của người đang nói. Cách gọi người đang nói "
                    + "lấy từ gợi ý giọng của lần gọi này.";

    private SpeakerHint() {}

    public static String canonical(String address) {
        if (SpeakerPitch.isCertain(address)) return address;
        return SpeakerPitch.UNKNOWN;
    }

    public static String chatRole(String address) {
        switch (canonical(address)) {
            case SpeakerPitch.CHI:
                return "Chị";
            case SpeakerPitch.BAN_NHO:
                return "Bạn nhỏ";
            case SpeakerPitch.ANH:
                return "Anh";
            default:
                return "Khách";
        }
    }

    public static String liveHint(String address, boolean resumed) {
        String group = canonical(address);
        StringBuilder sb = new StringBuilder();
        sb.append("(Không đọc câu này thành tiếng. ");
        if (resumed) {
            sb.append("Phiên vừa được nối lại. Người vừa gọi tên có thể khác người lúc nãy. ");
            sb.append("Bỏ cách gọi của người nói trước. ");
        } else {
            sb.append("Có người vừa gọi tên Ly Ly. ");
        }
        sb.append("Gợi ý giọng đo bằng cao độ: ").append(group).append(". ");
        switch (group) {
            case SpeakerPitch.ANH:
                sb.append("Giọng nam trưởng thành: chào anh thật ngắn, ấm, xưng em gọi anh, ");
                sb.append("không gọi tên riêng, rồi hỏi anh cần gì. ");
                sb.append("Nếu nghe rõ giọng cao trẻ em thì gọi bé hoặc bạn nhỏ và xưng chị, không giữ anh.");
                break;
            case SpeakerPitch.CHI:
                sb.append("Giọng nữ trưởng thành: chào chị thật ngắn, ấm, xưng em gọi chị, ");
                sb.append("không gọi tên riêng, rồi hỏi chị cần gì. ");
                sb.append("Nếu nghe rõ giọng cao trẻ em thì gọi bé hoặc bạn nhỏ và xưng chị.");
                break;
            case SpeakerPitch.BAN_NHO:
                sb.append("Giọng trẻ em: chào bé thật ngắn, vui, gọi bé hoặc bạn nhỏ, ");
                sb.append("xưng chị, không xưng em, không gọi tên riêng, rồi hỏi bé cần gì. ");
                sb.append("Không gọi bé là anh.");
                break;
            default:
                sb.append("Máy chưa đo chắc. Em tự nghe giọng: nam trưởng thành thì gọi anh và xưng em; ");
                sb.append("nữ trưởng thành thì gọi chị và xưng em; ");
                sb.append("giọng cao trẻ em thì gọi bé hoặc bạn nhỏ và xưng chị. ");
                sb.append("Nếu nghe vẫn chưa chắc, chào mà không dùng anh, chị hay bé, ");
                sb.append("hoặc hỏi một câu ngắn xem nên gọi thế nào. Không mặc định gọi anh.");
                break;
        }
        sb.append(')');
        return sb.toString();
    }
}
