/**
 * 内置原生 Emoji 分组 + 2 套精选驾考/日常静态矢量表情包（与后端 ChatStickerCatalog.java 白名单 100% 对齐）。
 */

export const REACTION_EMOJIS = ['👍', '👌', '❤️', '🙏', '🎉', '❓']

export const EMOJI_GROUPS = [
  {
    code: 'faces',
    label: '常用笑脸',
    items: [
      '😀', '😁', '😂', '🤣', '😊', '😇', '🙂', '😉', '😍', '🥰',
      '😘', '😋', '😎', '🤩', '🥳', '🤔', '🤨', '😐', '🙄', '😏',
      '😌', '😴', '😅', '😬', '😮', '😲', '😳', '🥺', '😭', '😤',
      '😠', '🤯', '😱', '😰', '🤗', '🤭', '🤫', '🫡', '🫠', '🤝',
    ],
  },
  {
    code: 'gestures',
    label: '手势互动',
    items: [
      '👍', '👎', '👌', '✌️', '🤞', '🤟', '🤘', '👏', '🙌', '🫶',
      '🙏', '💪', '👋', '🤚', '✋', '🖐️', '☝️', '👆', '👇', '👉',
      '👈', '✊', '👊', '🤛', '🤜', '✍️', '👀', '💡', '🔥', '✨',
      '💯', '✅', '❌', '❓', '❗', '⭐', '🌟', '🎉', '🎊', '🏆',
    ],
  },
  {
    code: 'driving',
    label: '驾考与出行',
    items: [
      '🚗', '🚙', '🚕', '🚌', '🏎️', '🚓', '🚑', '🚚', '🛵', '🚲',
      '🚦', '🚥', '🛑', '🚧', '⛽', '🛣️', '🛤️', '🅿️', '🧭', '🗺️',
      '📍', '⏱️', '📅', '📝', '📚', '📖', '🎓', '🪪', '🔑', '🛞',
      '⚙️', '🔧', '🌧️', '☀️', '🌙', '🌈', '☕', '🧋', '🍀', '🎯',
    ],
  },
  {
    code: 'hearts',
    label: '心情鼓励',
    items: [
      '❤️', '🧡', '💛', '💚', '💙', '💜', '🤍', '💖', '💝', '💘',
      '🌸', '🌻', '🌹', '💐', '🎈', '🎁', '🥇', '🥈', '🥉', '🎖️',
      '🚀', '⚡', '🎵', '🎶', '🔔', '📢', '💬', '📌', '📎', '🧾',
    ],
  },
]

function makeStickerSvg({ bg1, bg2, badge, icon, label, ink = '#ffffff' }) {
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 120 120" role="img" aria-label="${label}">
    <defs>
      <linearGradient id="g-${badge}" x1="0" y1="0" x2="1" y2="1">
        <stop offset="0%" stop-color="${bg1}"/>
        <stop offset="100%" stop-color="${bg2}"/>
      </linearGradient>
    </defs>
    <rect x="6" y="6" width="108" height="108" rx="26" fill="url(#g-${badge})" />
    <rect x="10" y="10" width="100" height="100" rx="22" fill="none" stroke="rgba(255,255,255,0.32)" stroke-width="2"/>
    <text x="60" y="62" text-anchor="middle" font-size="40">${icon}</text>
    <rect x="18" y="80" width="84" height="24" rx="12" fill="rgba(15,23,42,0.22)"/>
    <text x="60" y="96" text-anchor="middle" font-size="13" font-weight="700" fill="${ink}" font-family="system-ui, -apple-system, sans-serif">${label}</text>
  </svg>`
}

export const DRIVING_STICKERS = [
  { packCode: 'driving_pack', stickerCode: 'pass_first_try', label: '一把过', icon: '🏆', bg1: '#2563EB', bg2: '#1D4ED8' },
  { packCode: 'driving_pack', stickerCode: 'subject2_steady', label: '科二稳了', icon: '🚗', bg1: '#0EA5E9', bg2: '#0284C7' },
  { packCode: 'driving_pack', stickerCode: 'reverse_perfect', label: '倒库不压线', icon: '🎯', bg1: '#10B981', bg2: '#059669' },
  { packCode: 'driving_pack', stickerCode: 'coach_guide_me', label: '教练求带', icon: '🙏', bg1: '#F59E0B', bg2: '#D97706' },
  { packCode: 'driving_pack', stickerCode: 'book_practice', label: '预约练车', icon: '📅', bg1: '#3B82F6', bg2: '#2563EB' },
  { packCode: 'driving_pack', stickerCode: 'quiz_sprint', label: '刷题冲刺', icon: '🔥', bg1: '#EF4444', bg2: '#DC2626' },
  { packCode: 'driving_pack', stickerCode: 'exam_blessing', label: '考前拜拜', icon: '🍀', bg1: '#14B8A6', bg2: '#0D9488' },
  { packCode: 'driving_pack', stickerCode: 'got_license', label: '顺利拿证', icon: '🪪', bg1: '#6366F1', bg2: '#4F46E5' },
  { packCode: 'driving_pack', stickerCode: 'stay_calm', label: '心态稳住', icon: '😎', bg1: '#475569', bg2: '#334155' },
  { packCode: 'driving_pack', stickerCode: 'copy_that', label: '已阅收到', icon: '👌', bg1: '#22C55E', bg2: '#16A34A' },
  { packCode: 'driving_pack', stickerCode: 'thanks_coach', label: '辛苦教练', icon: '☕', bg1: '#D97706', bg2: '#B45309' },
  { packCode: 'driving_pack', stickerCode: 'full_score', label: '满分通过', icon: '💯', bg1: '#EC4899', bg2: '#DB2777' },
].map((item) => ({
  ...item,
  svg: makeStickerSvg({ ...item, badge: `${item.packCode}-${item.stickerCode}` }),
}))

export const DAILY_STICKERS = [
  { packCode: 'daily_pack', stickerCode: 'thumbs_up', label: '收到点赞', icon: '👍', bg1: '#3B82F6', bg2: '#1D4ED8' },
  { packCode: 'daily_pack', stickerCode: 'keep_going', label: '加油冲鸭', icon: '🚀', bg1: '#F97316', bg2: '#EA580C' },
  { packCode: 'daily_pack', stickerCode: 'thank_you', label: '谢谢啦', icon: '🌸', bg1: '#EC4899', bg2: '#DB2777' },
  { packCode: 'daily_pack', stickerCode: 'finger_heart', label: '比心', icon: '🫶', bg1: '#F43F5E', bg2: '#E11D48' },
  { packCode: 'daily_pack', stickerCode: 'on_the_way', label: '在路上', icon: '🏃', bg1: '#06B6D4', bg2: '#0891B2' },
  { packCode: 'daily_pack', stickerCode: 'no_problem', label: '没问题', icon: '✅', bg1: '#10B981', bg2: '#059669' },
  { packCode: 'daily_pack', stickerCode: 'wait_a_moment', label: '稍等一下', icon: '⏱️', bg1: '#8B5CF6', bg2: '#7C3AED' },
  { packCode: 'daily_pack', stickerCode: 'question_mark', label: '疑惑问号', icon: '🤔', bg1: '#64748B', bg2: '#475569' },
  { packCode: 'daily_pack', stickerCode: 'celebrate', label: '开心撒花', icon: '🎉', bg1: '#F59E0B', bg2: '#D97706' },
  { packCode: 'daily_pack', stickerCode: 'handshake', label: '握手合作', icon: '🤝', bg1: '#2563EB', bg2: '#1E40AF' },
  { packCode: 'daily_pack', stickerCode: 'salute_thanks', label: '抱拳致谢', icon: '🫡', bg1: '#0EA5E9', bg2: '#0369A1' },
  { packCode: 'daily_pack', stickerCode: 'good_night', label: '晚安好梦', icon: '🌙', bg1: '#4F46E5', bg2: '#3730A3' },
].map((item) => ({
  ...item,
  svg: makeStickerSvg({ ...item, badge: `${item.packCode}-${item.stickerCode}` }),
}))

export const ALL_STICKERS = [...DRIVING_STICKERS, ...DAILY_STICKERS]

export const STICKER_PACKS = [
  { code: 'driving_pack', label: '驾考主题', items: DRIVING_STICKERS },
  { code: 'daily_pack', label: '日常常用', items: DAILY_STICKERS },
]

const STICKER_MAP = new Map(ALL_STICKERS.map((s) => [`${s.packCode}:${s.stickerCode}`, s]))

export function findSticker(packCode, stickerCode) {
  if (!packCode || !stickerCode) return null
  return STICKER_MAP.get(`${packCode}:${stickerCode}`) || null
}
