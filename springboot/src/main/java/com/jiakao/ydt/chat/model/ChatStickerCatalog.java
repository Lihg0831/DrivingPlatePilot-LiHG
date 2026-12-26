package com.jiakao.ydt.chat.model;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 内置静态表情包与气泡表态白名单（前后端一致，零外链 URL 注入）。
 */
public final class ChatStickerCatalog {

    private ChatStickerCatalog() {}

    public record StickerDef(String packCode, String stickerCode, String label) {}

    public static final Set<String> ALLOWED_REACTIONS = Set.of("👍", "👌", "❤️", "🙏", "🎉", "❓");

    public static final List<StickerDef> ALL_STICKERS = List.of(
            // driving_pack (12)
            new StickerDef("driving_pack", "pass_first_try", "一把过"),
            new StickerDef("driving_pack", "subject2_steady", "科二稳了"),
            new StickerDef("driving_pack", "reverse_perfect", "倒库不压线"),
            new StickerDef("driving_pack", "coach_guide_me", "教练求带"),
            new StickerDef("driving_pack", "book_practice", "预约练车"),
            new StickerDef("driving_pack", "quiz_sprint", "刷题冲刺"),
            new StickerDef("driving_pack", "exam_blessing", "考前拜拜"),
            new StickerDef("driving_pack", "got_license", "顺利拿证"),
            new StickerDef("driving_pack", "stay_calm", "心态稳住"),
            new StickerDef("driving_pack", "copy_that", "已阅收到"),
            new StickerDef("driving_pack", "thanks_coach", "辛苦教练"),
            new StickerDef("driving_pack", "full_score", "满分通过"),
            // daily_pack (12)
            new StickerDef("daily_pack", "thumbs_up", "收到点赞"),
            new StickerDef("daily_pack", "keep_going", "加油冲鸭"),
            new StickerDef("daily_pack", "thank_you", "谢谢啦"),
            new StickerDef("daily_pack", "finger_heart", "比心"),
            new StickerDef("daily_pack", "on_the_way", "在路上"),
            new StickerDef("daily_pack", "no_problem", "没问题"),
            new StickerDef("daily_pack", "wait_a_moment", "稍等一下"),
            new StickerDef("daily_pack", "question_mark", "疑惑问号"),
            new StickerDef("daily_pack", "celebrate", "开心撒花"),
            new StickerDef("daily_pack", "handshake", "握手合作"),
            new StickerDef("daily_pack", "salute_thanks", "抱拳致谢"),
            new StickerDef("daily_pack", "good_night", "晚安好梦")
    );

    private static final Map<String, StickerDef> BY_KEY = new LinkedHashMap<>();

    static {
        for (StickerDef s : ALL_STICKERS) {
            BY_KEY.put(s.packCode() + ":" + s.stickerCode(), s);
        }
    }

    public static boolean isValidSticker(String packCode, String stickerCode) {
        if (packCode == null || stickerCode == null) {
            return false;
        }
        return BY_KEY.containsKey(packCode.trim() + ":" + stickerCode.trim());
    }

    public static StickerDef findSticker(String packCode, String stickerCode) {
        if (packCode == null || stickerCode == null) {
            return null;
        }
        return BY_KEY.get(packCode.trim() + ":" + stickerCode.trim());
    }

    public static boolean isValidReaction(String emojiCode) {
        return emojiCode != null && ALLOWED_REACTIONS.contains(emojiCode.trim());
    }
}
