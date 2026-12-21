/**
 * 项目图标（项目工作区批次 Q7-1，2026-12-20）：纯函数清单 / 搜索 / 校验。
 *
 * 值域与后端 AssistantFolderService.normalizeIcon 完全一致（契约 §3.6 / §5.3）：
 * - null / 精确空串 = 恢复默认文件夹图标；
 * - `lucide:<name>`：总长 ≤64，key 匹配 ^[a-z0-9-]+$ 且在 73 白名单内（大小写敏感）；
 * - 单个 Unicode emoji：码点 ≤16 且整体 ≤64 字符，支持 keycap / flag / ZWJ / 肤色 / tag 序列；
 * - 其余（HTML / SVG / URL / 任意串 / 空白包裹 / 孤立组合符）一律非法。
 *
 * 中文关键词只在前端维护，不改变 key 集合；LUCIDE_ICONS 的 key 集合必须与后端
 * LUCIDE_WHITELIST 完全相等（projectIcon.test.ts 有集合同步测试，任何一边改 key 都会红）。
 */

export interface EmojiItem {
  /** Unicode emoji 文本（原样存取，不做 NFC/NFD 改写） */
  value: string;
  /** 中文名（供 aria-label / 悬停提示） */
  name: string;
  /** 中文搜索关键词（另附少量英文别名） */
  keywords: string[];
}

export interface EmojiGroup {
  id: string;
  label: string;
  items: EmojiItem[];
}

export interface LucideIconItem {
  /** 与后端 LUCIDE_WHITELIST 逐字一致（小写 kebab-case） */
  key: string;
  /** 中文名（供 aria-label / 悬停提示） */
  name: string;
  /** 中文搜索关键词 + 英文 key 已在搜索里单独匹配 */
  keywords: string[];
}

export interface NormalizedProjectIcon {
  ok: boolean;
  /** 合法值（null = 恢复默认文件夹图标）；非法时为 null */
  value: string | null;
  /** 非法原因（人话）；合法时为 null */
  error: string | null;
}

export interface ClassifiedProjectIcon {
  kind: 'default' | 'emoji' | 'lucide';
  /** 传给后端的规范值；default 时为 null */
  value: string | null;
  /** lucide 图标 key（不含 `lucide:` 前缀）；非 lucide 时为 null */
  key: string | null;
}

export const MAX_ICON_LENGTH = 64;
export const MAX_EMOJI_CODE_POINTS = 16;

export const PROJECT_ICON_ERROR = {
  lucideTooLong: '图标值太长：最多 64 个字符',
  lucideBadKey: '图标名称格式不正确',
  lucideUnknownKey: '图标名称不在可选范围内',
  emojiTooLong: '图标太长：最多 16 个字符',
  emojiBadFormat: '图标格式不正确：请选择表情或内置图标'
} as const;

/** 表情常用清单（分组；含带组合符的长表情：家庭 / 肤色 / 国旗 / keycap / 彩虹旗） */
export const EMOJI_GROUPS: readonly EmojiGroup[] = [
  {
    id: 'work',
    label: '常用',
    items: [
      { value: '💼', name: '公文包', keywords: ['工作', '项目', '商务', '公文包', 'briefcase'] },
      { value: '💻', name: '电脑', keywords: ['电脑', '笔记本', '工作', '编程', 'computer', 'laptop'] },
      { value: '📁', name: '文件夹', keywords: ['文件夹', '项目', '目录', 'folder'] },
      { value: '📂', name: '打开的文件夹', keywords: ['文件夹', '项目', '目录', 'folder', 'open'] },
      { value: '📄', name: '文档', keywords: ['文档', '文件', '报告', 'doc', 'page'] },
      { value: '📝', name: '记事', keywords: ['笔记', '记录', '编辑', '备忘', 'memo', 'note'] },
      { value: '📊', name: '图表', keywords: ['图表', '数据', '统计', '柱状图', 'chart', 'data'] },
      { value: '📈', name: '上涨', keywords: ['增长', '趋势', '图表', '上升', 'chart', 'up'] },
      { value: '📉', name: '下跌', keywords: ['下降', '趋势', '图表', '下跌', 'chart', 'down'] },
      { value: '📅', name: '日历', keywords: ['日历', '日程', '日期', '会议', 'calendar', 'date'] },
      { value: '📌', name: '图钉', keywords: ['置顶', '图钉', '固定', 'pin'] },
      { value: '📎', name: '回形针', keywords: ['附件', '回形针', 'attach', 'clip'] },
      { value: '🗂️', name: '文件柜', keywords: ['归档', '分类', '文件柜', 'archive'] },
      { value: '🗃️', name: '卡片盒', keywords: ['收纳', '卡片盒', '资料', 'box'] },
      { value: '🗄️', name: '抽屉柜', keywords: ['档案', '抽屉柜', '资料', 'cabinet'] },
      { value: '📋', name: '剪贴板', keywords: ['清单', '列表', '任务', '剪贴板', 'clipboard', 'list'] },
      { value: '🧾', name: '票据', keywords: ['票据', '发票', '收据', 'receipt'] },
      { value: '🖊️', name: '钢笔', keywords: ['笔', '书写', '编辑', 'pen'] },
      { value: '✏️', name: '铅笔', keywords: ['铅笔', '书写', '编辑', 'pencil'] },
      { value: '📏', name: '尺子', keywords: ['尺子', '测量', '设计', 'ruler'] },
      { value: '🧮', name: '算盘', keywords: ['算盘', '计算', '财务', 'abacus'] }
    ]
  },
  {
    id: 'people',
    label: '人物',
    items: [
      { value: '👤', name: '人物', keywords: ['人物', '用户', '个人', 'user', 'profile'] },
      { value: '👥', name: '团队', keywords: ['团队', '成员', '用户组', '多人', 'team', 'users'] },
      { value: '👨‍💻', name: '男程序员', keywords: ['程序员', '开发', '电脑', '工作', 'developer'] },
      { value: '👩‍💻', name: '女程序员', keywords: ['程序员', '开发', '电脑', '工作', 'developer'] },
      { value: '🧑‍💼', name: '职员', keywords: ['职员', '办公', '商务', '工作', 'office'] },
      { value: '🧑‍🏫', name: '老师', keywords: ['老师', '教学', '学习', 'teacher'] },
      { value: '🧑‍🔬', name: '科研人员', keywords: ['科研', '实验', '研究', 'scientist'] },
      { value: '🧑‍🎨', name: '设计师', keywords: ['设计师', '设计', '创作', 'artist'] },
      { value: '👨‍👩‍👧‍👦', name: '家庭', keywords: ['家庭', '家人', '全家', 'family'] },
      { value: '🧑‍🤝‍🧑', name: '伙伴', keywords: ['伙伴', '合作', '朋友', 'partner'] },
      { value: '👷', name: '工程师', keywords: ['工程师', '施工', '建造', 'engineer'] },
      { value: '🕵️', name: '侦探', keywords: ['侦探', '调查', '排查', 'detective'] },
      { value: '🏳️‍🌈', name: '彩虹旗', keywords: ['彩虹旗', '旗帜', '多元', 'flag'] }
    ]
  },
  {
    id: 'faces',
    label: '表情',
    items: [
      { value: '😀', name: '开心', keywords: ['开心', '微笑', '高兴', 'smile'] },
      { value: '😄', name: '大笑', keywords: ['大笑', '开心', '高兴', 'laugh'] },
      { value: '😅', name: '冷汗笑', keywords: ['尴尬', '汗', '还好', 'sweat'] },
      { value: '😂', name: '笑哭', keywords: ['笑哭', '搞笑', '开心', 'laugh'] },
      { value: '🙂', name: '微笑', keywords: ['微笑', '友好', '点头', 'smile'] },
      { value: '😉', name: '眨眼', keywords: ['眨眼', '调皮', 'wink'] },
      { value: '😍', name: '喜欢', keywords: ['喜欢', '爱心眼', '喜爱', 'love'] },
      { value: '🤔', name: '思考', keywords: ['思考', '考虑', '疑问', 'think'] },
      { value: '😎', name: '酷', keywords: ['酷', '墨镜', '自信', 'cool'] },
      { value: '😴', name: '睡觉', keywords: ['睡觉', '休息', '困', 'sleep'] },
      { value: '😭', name: '大哭', keywords: ['哭', '难过', '伤心', 'cry'] },
      { value: '😡', name: '生气', keywords: ['生气', '愤怒', '不满', 'angry'] },
      { value: '😱', name: '惊讶', keywords: ['惊讶', '震惊', '害怕', 'shock'] },
      { value: '🙌', name: '欢呼', keywords: ['欢呼', '举手', '成功', 'hooray'] },
      { value: '👏', name: '鼓掌', keywords: ['鼓掌', '称赞', '欢迎', 'clap'] },
      { value: '👍', name: '点赞', keywords: ['点赞', '好', '同意', '赞', 'thumbs', 'like'] },
      { value: '👍🏽', name: '点赞（肤色）', keywords: ['点赞', '好', '同意', '赞', 'thumbs', 'like'] },
      { value: '👎', name: '点踩', keywords: ['点踩', '不好', '反对', 'thumbs', 'dislike'] },
      { value: '👌', name: '没问题', keywords: ['没问题', '好的', 'ok', 'okay'] },
      { value: '🙏', name: '感谢', keywords: ['感谢', '拜托', '祈祷', 'thanks'] },
      { value: '💪', name: '加油', keywords: ['加油', '力量', '努力', 'strong'] },
      { value: '👀', name: '眼睛', keywords: ['眼睛', '关注', '查看', 'watch'] },
      { value: '✨', name: '闪光', keywords: ['闪光', '魔法', '灵感', 'sparkle'] }
    ]
  },
  {
    id: 'tools',
    label: '物件',
    items: [
      { value: '🔨', name: '锤子', keywords: ['锤子', '工具', '打造', 'hammer'] },
      { value: '🔧', name: '扳手', keywords: ['扳手', '维修', '工具', 'wrench'] },
      { value: '🛠️', name: '工具', keywords: ['工具', '维修', '锤子', '扳手', 'tools'] },
      { value: '⚙️', name: '齿轮', keywords: ['齿轮', '设置', '配置', 'gear'] },
      { value: '🔩', name: '螺母', keywords: ['螺母', '零件', '螺丝', 'nut'] },
      { value: '🧰', name: '工具箱', keywords: ['工具箱', '工具', '维修', 'toolbox'] },
      { value: '🔍', name: '放大镜', keywords: ['搜索', '查找', '放大镜', 'search'] },
      { value: '🔎', name: '放大镜（右）', keywords: ['搜索', '查找', '放大镜', 'search'] },
      { value: '🔑', name: '钥匙', keywords: ['钥匙', '权限', '关键', 'key'] },
      { value: '🔒', name: '锁', keywords: ['锁', '安全', '加密', 'lock'] },
      { value: '🔓', name: '开锁', keywords: ['解锁', '打开', '安全', 'unlock'] },
      { value: '🗝️', name: '旧钥匙', keywords: ['钥匙', '钥匙串', '旧钥匙', 'key'] },
      { value: '📦', name: '包裹', keywords: ['包裹', '盒子', '包', 'package'] },
      { value: '🎁', name: '礼物', keywords: ['礼物', '礼品', '福利', 'gift'] },
      { value: '🏷️', name: '标签', keywords: ['标签', '价格', '分类', 'tag'] },
      { value: '🧭', name: '指南针', keywords: ['指南针', '方向', '导航', 'compass'] },
      { value: '🗺️', name: '地图', keywords: ['地图', '路线', '位置', 'map'] },
      { value: '🧱', name: '砖块', keywords: ['砖块', '构建', '搭建', 'brick'] },
      { value: '🖥️', name: '台式电脑', keywords: ['电脑', '显示器', '桌面', 'desktop'] },
      { value: '📱', name: '手机', keywords: ['手机', '移动', '电话', 'phone'] }
    ]
  },
  {
    id: 'nature',
    label: '自然',
    items: [
      { value: '⭐', name: '星星', keywords: ['星星', '收藏', '星', 'star'] },
      { value: '🌟', name: '闪亮星星', keywords: ['闪亮', '星星', '推荐', 'star'] },
      { value: '💡', name: '灯泡', keywords: ['灯泡', '灵感', '想法', 'idea'] },
      { value: '🔥', name: '火焰', keywords: ['火', '热门', '火焰', 'fire'] },
      { value: '⚡', name: '闪电', keywords: ['闪电', '快速', '电力', 'zap'] },
      { value: '☁️', name: '云', keywords: ['云', '天气', '云端', 'cloud'] },
      { value: '🌧️', name: '下雨', keywords: ['雨', '下雨', '天气', 'rain'] },
      { value: '🌈', name: '彩虹', keywords: ['彩虹', '天气', '多彩', 'rainbow'] },
      { value: '🌊', name: '海浪', keywords: ['海浪', '海洋', '波浪', 'wave'] },
      { value: '🌱', name: '幼苗', keywords: ['幼苗', '成长', '新芽', 'seed'] },
      { value: '🌳', name: '大树', keywords: ['树', '大树', '自然', 'tree'] },
      { value: '🌲', name: '松树', keywords: ['松树', '森林', '自然', 'pine'] },
      { value: '🌿', name: '叶子', keywords: ['叶子', '植物', '自然', 'leaf'] },
      { value: '🍀', name: '四叶草', keywords: ['四叶草', '幸运', '草', 'clover'] },
      { value: '🌸', name: '樱花', keywords: ['樱花', '花', '春天', 'flower'] },
      { value: '🌻', name: '向日葵', keywords: ['向日葵', '花', '太阳', 'sunflower'] },
      { value: '☀️', name: '太阳', keywords: ['太阳', '晴天', '天气', 'sun'] },
      { value: '🌙', name: '月亮', keywords: ['月亮', '夜晚', '夜间', 'moon'] },
      { value: '❄️', name: '雪花', keywords: ['雪花', '冬天', '冷', 'snow'] },
      { value: '🌍', name: '地球', keywords: ['地球', '全球', '世界', 'globe'] }
    ]
  },
  {
    id: 'life',
    label: '生活',
    items: [
      { value: '🚀', name: '火箭', keywords: ['火箭', '发布', '启动', '上线', 'rocket'] },
      { value: '✈️', name: '飞机', keywords: ['飞机', '出行', '旅行', 'plane'] },
      { value: '🚗', name: '汽车', keywords: ['汽车', '出行', '交通', 'car'] },
      { value: '🚲', name: '自行车', keywords: ['自行车', '骑行', '交通', 'bike'] },
      { value: '🚢', name: '轮船', keywords: ['轮船', '出海', '交通', 'ship'] },
      { value: '🏠', name: '房子', keywords: ['房子', '家', '首页', 'home'] },
      { value: '🏢', name: '大楼', keywords: ['大楼', '公司', '建筑', 'building'] },
      { value: '🏫', name: '学校', keywords: ['学校', '学习', '教育', 'school'] },
      { value: '🏥', name: '医院', keywords: ['医院', '医疗', '健康', 'hospital'] },
      { value: '🎯', name: '靶心', keywords: ['目标', '靶心', '聚焦', 'target'] },
      { value: '🎨', name: '调色板', keywords: ['设计', '画画', '调色板', 'palette'] },
      { value: '🎵', name: '音符', keywords: ['音乐', '歌曲', '音频', 'music'] },
      { value: '🎬', name: '场记板', keywords: ['视频', '电影', '拍摄', 'movie'] },
      { value: '📷', name: '相机', keywords: ['相机', '拍照', '照片', 'camera'] },
      { value: '🎮', name: '游戏手柄', keywords: ['游戏', '娱乐', 'play'] },
      { value: '🏆', name: '奖杯', keywords: ['奖杯', '冠军', '胜利', 'trophy'] },
      { value: '🥇', name: '金牌', keywords: ['金牌', '第一名', '奖励', 'medal'] },
      { value: '⚽', name: '足球', keywords: ['足球', '运动', '比赛', 'soccer'] },
      { value: '🏀', name: '篮球', keywords: ['篮球', '运动', '比赛', 'basketball'] },
      { value: '☕', name: '咖啡', keywords: ['咖啡', '休息', '茶歇', 'coffee'] },
      { value: '🍵', name: '茶', keywords: ['茶', '休息', '饮品', 'tea'] },
      { value: '🍎', name: '苹果', keywords: ['苹果', '水果', '健康', 'apple'] },
      { value: '🎂', name: '蛋糕', keywords: ['蛋糕', '庆祝', '生日', 'cake'] }
    ]
  },
  {
    id: 'marks',
    label: '标记',
    items: [
      { value: '✅', name: '完成', keywords: ['完成', '对勾', '通过', 'check', 'done'] },
      { value: '❌', name: '错误', keywords: ['错误', '叉', '不通过', 'cross'] },
      { value: '⚠️', name: '警告', keywords: ['警告', '注意', '提醒', 'warning'] },
      { value: '❗', name: '感叹号', keywords: ['感叹号', '注意', '重要', 'exclaim'] },
      { value: '❓', name: '问号', keywords: ['问号', '疑问', '问题', 'question'] },
      { value: '🔴', name: '红点', keywords: ['红点', '红色', '重要', 'red'] },
      { value: '🟠', name: '橙点', keywords: ['橙点', '橙色', '提醒', 'orange'] },
      { value: '🟡', name: '黄点', keywords: ['黄点', '黄色', '注意', 'yellow'] },
      { value: '🟢', name: '绿点', keywords: ['绿点', '绿色', '完成', 'green'] },
      { value: '🔵', name: '蓝点', keywords: ['蓝点', '蓝色', '信息', 'blue'] },
      { value: '🟣', name: '紫点', keywords: ['紫点', '紫色', '特殊', 'purple'] },
      { value: '⚫', name: '黑点', keywords: ['黑点', '黑色', 'black'] },
      { value: '⚪', name: '白点', keywords: ['白点', '白色', 'white'] },
      { value: '🇨🇳', name: '中国国旗', keywords: ['国旗', '中国', 'flag', 'china'] },
      { value: '🇺🇸', name: '美国国旗', keywords: ['国旗', '美国', 'flag', 'usa'] },
      { value: '🇯🇵', name: '日本国旗', keywords: ['国旗', '日本', 'flag', 'japan'] },
      { value: '🇬🇧', name: '英国国旗', keywords: ['国旗', '英国', 'flag', 'uk'] },
      { value: '1️⃣', name: '数字一', keywords: ['数字', '一', '1', 'one', 'keycap'] },
      { value: '2️⃣', name: '数字二', keywords: ['数字', '二', '2', 'two', 'keycap'] },
      { value: '3️⃣', name: '数字三', keywords: ['数字', '三', '3', 'three', 'keycap'] },
      { value: '#️⃣', name: '井号', keywords: ['井号', '话题', '标签', 'hash'] },
      { value: '*️⃣', name: '星号', keywords: ['星号', '标记', 'asterisk'] }
    ]
  }
];

/** Lucide 图标 73 个 key（与后端 AssistantFolderService.LUCIDE_WHITELIST 完全一致，大小写敏感） */
export const LUCIDE_ICONS: readonly LucideIconItem[] = [
  { key: 'activity', name: '活动', keywords: ['活动', '脉搏', '动态', '图表', '数据', 'pulse'] },
  { key: 'alarm-clock', name: '闹钟', keywords: ['闹钟', '提醒', '定时', '时间'] },
  { key: 'archive', name: '归档', keywords: ['归档', '存档', '收纳'] },
  { key: 'award', name: '奖章', keywords: ['奖章', '荣誉', '奖励', '奖'] },
  { key: 'bell', name: '铃铛', keywords: ['铃铛', '通知', '提醒'] },
  { key: 'book', name: '书本', keywords: ['书', '书本', '阅读', '文档'] },
  { key: 'book-open', name: '翻开的书', keywords: ['书', '阅读', '学习', '手册'] },
  { key: 'bookmark', name: '书签', keywords: ['书签', '收藏', '标记'] },
  { key: 'box', name: '盒子', keywords: ['盒子', '箱子', '包装'] },
  { key: 'briefcase', name: '公文包', keywords: ['公文包', '工作', '商务', '项目'] },
  { key: 'building', name: '大楼', keywords: ['大楼', '建筑', '公司', '办公室'] },
  { key: 'calculator', name: '计算器', keywords: ['计算器', '计算', '财务', '算数'] },
  { key: 'calendar', name: '日历', keywords: ['日历', '日程', '日期', '会议'] },
  { key: 'camera', name: '相机', keywords: ['相机', '拍照', '照片', '摄影'] },
  { key: 'check', name: '对勾', keywords: ['对勾', '完成', '确认', '勾选'] },
  { key: 'clipboard', name: '剪贴板', keywords: ['剪贴板', '清单', '记录', '任务'] },
  { key: 'clock', name: '时钟', keywords: ['时钟', '时间', '计时'] },
  { key: 'cloud', name: '云', keywords: ['云', '云端', '云盘', '天气'] },
  { key: 'code', name: '代码', keywords: ['代码', '编程', '开发', '程序'] },
  { key: 'coffee', name: '咖啡', keywords: ['咖啡', '休息', '茶歇'] },
  { key: 'compass', name: '指南针', keywords: ['指南针', '导航', '方向', '探索'] },
  { key: 'database', name: '数据库', keywords: ['数据库', '数据', '存储'] },
  { key: 'download', name: '下载', keywords: ['下载', '导出', '保存'] },
  { key: 'file', name: '文件', keywords: ['文件', '文档'] },
  { key: 'file-text', name: '文本文档', keywords: ['文档', '文本', '文件', '报告'] },
  { key: 'filter', name: '筛选', keywords: ['筛选', '过滤', '条件'] },
  { key: 'flag', name: '旗帜', keywords: ['旗帜', '标记', '里程碑'] },
  { key: 'folder', name: '文件夹', keywords: ['文件夹', '目录', '项目'] },
  { key: 'gift', name: '礼物', keywords: ['礼物', '礼品', '福利'] },
  { key: 'globe', name: '地球', keywords: ['地球', '全球', '世界', '网络'] },
  { key: 'graduation-cap', name: '学士帽', keywords: ['学士帽', '学习', '毕业', '教育', '课程'] },
  { key: 'hammer', name: '锤子', keywords: ['锤子', '工具', '构建', '打造'] },
  { key: 'heart', name: '爱心', keywords: ['爱心', '喜欢', '收藏', '心'] },
  { key: 'home', name: '房子', keywords: ['房子', '首页', '家', '主页'] },
  { key: 'image', name: '图片', keywords: ['图片', '图像', '照片', '相册'] },
  { key: 'inbox', name: '收件箱', keywords: ['收件箱', '收件', '消息'] },
  { key: 'key', name: '钥匙', keywords: ['钥匙', '密钥', '权限', '关键'] },
  { key: 'layers', name: '图层', keywords: ['图层', '层级', '分组', '堆叠'] },
  { key: 'lightbulb', name: '灯泡', keywords: ['灯泡', '灵感', '想法', '创意'] },
  { key: 'link', name: '链接', keywords: ['链接', '网址', '关联'] },
  { key: 'list', name: '列表', keywords: ['列表', '清单', '目录'] },
  { key: 'lock', name: '锁', keywords: ['锁', '安全', '加密', '锁定'] },
  { key: 'mail', name: '邮件', keywords: ['邮件', '信封', '信箱'] },
  { key: 'map', name: '地图', keywords: ['地图', '位置', '路线'] },
  { key: 'message-circle', name: '消息', keywords: ['消息', '聊天', '对话', '评论'] },
  { key: 'music', name: '音乐', keywords: ['音乐', '歌曲', '音频'] },
  { key: 'package', name: '包裹', keywords: ['包裹', '包', '盒子', '组件'] },
  { key: 'palette', name: '调色板', keywords: ['调色板', '设计', '颜色', '画板'] },
  { key: 'pen', name: '笔', keywords: ['笔', '编辑', '书写', '画笔'] },
  { key: 'phone', name: '电话', keywords: ['电话', '通话', '联系'] },
  { key: 'play', name: '播放', keywords: ['播放', '开始', '视频', '运行'] },
  { key: 'puzzle', name: '拼图', keywords: ['拼图', '扩展', '插件', '组合'] },
  { key: 'refresh-cw', name: '刷新', keywords: ['刷新', '同步', '循环', '更新'] },
  { key: 'rocket', name: '火箭', keywords: ['火箭', '发布', '启动', '上线'] },
  { key: 'search', name: '搜索', keywords: ['搜索', '查找', '放大镜'] },
  { key: 'server', name: '服务器', keywords: ['服务器', '主机', '服务', '部署'] },
  { key: 'settings', name: '设置', keywords: ['设置', '齿轮', '配置'] },
  { key: 'shield', name: '盾牌', keywords: ['盾牌', '安全', '防护', '保护'] },
  { key: 'shopping-cart', name: '购物车', keywords: ['购物车', '购物', '购买', '采购'] },
  { key: 'sparkles', name: '闪光', keywords: ['闪光', '魔法', '灵感', '智能', 'ai'] },
  { key: 'star', name: '星星', keywords: ['星星', '收藏', '置顶', '推荐'] },
  { key: 'tag', name: '标签', keywords: ['标签', '分类', '标记'] },
  { key: 'target', name: '目标', keywords: ['目标', '靶心', '聚焦'] },
  { key: 'terminal', name: '终端', keywords: ['终端', '命令行', '控制台'] },
  { key: 'trash-2', name: '垃圾桶', keywords: ['垃圾桶', '删除', '回收站'] },
  { key: 'trending-up', name: '上升趋势', keywords: ['趋势', '增长', '图表', '上升', '统计'] },
  { key: 'upload', name: '上传', keywords: ['上传', '导入', '提交'] },
  { key: 'user', name: '用户', keywords: ['用户', '个人', '人物'] },
  { key: 'users', name: '用户组', keywords: ['用户组', '团队', '成员', '多人'] },
  { key: 'video', name: '视频', keywords: ['视频', '摄像机', '录制', '会议'] },
  { key: 'wallet', name: '钱包', keywords: ['钱包', '财务', '资金', '账单'] },
  { key: 'wrench', name: '扳手', keywords: ['扳手', '维修', '工具', '设置'] },
  { key: 'zap', name: '闪电', keywords: ['闪电', '快速', '能量', '效率'] }
];

export const LUCIDE_KEYS: readonly string[] = LUCIDE_ICONS.map((item) => item.key);

const LUCIDE_KEY_SET: ReadonlySet<string> = new Set(LUCIDE_KEYS);

const LUCIDE_KEY_PATTERN = /^[a-z0-9-]+$/;

// ------------------------------------------------------------------ emoji 语法校验（与后端 isValidEmoji 同口径）

const VS16 = 0xfe0f;
const ZWJ = 0x200d;
const KEYCAP_ENCLOSING = 0x20e3;
const REGIONAL_INDICATOR_START = 0x1f1e6;
const REGIONAL_INDICATOR_END = 0x1f1ff;
const SKIN_TONE_START = 0x1f3fb;
const SKIN_TONE_END = 0x1f3ff;
const TAG_START = 0xe0020;
const TAG_END = 0xe007f;

const RE_EXTENDED_PICTOGRAPHIC = /^\p{Extended_Pictographic}$/u;
const RE_EMOJI = /^\p{Emoji}$/u;
const RE_EMOJI_COMPONENT = /^\p{Emoji_Component}$/u;
const RE_EMOJI_MODIFIER_BASE = /^\p{Emoji_Modifier_Base}$/u;

function codeUnitCount(cp: number): number {
  return cp > 0xffff ? 2 : 1;
}

function isPictographic(cp: number): boolean {
  const text = String.fromCodePoint(cp);
  return RE_EXTENDED_PICTOGRAPHIC.test(text) || (RE_EMOJI.test(text) && !RE_EMOJI_COMPONENT.test(text));
}

function isKeycapBase(cp: number): boolean {
  return (cp >= 0x30 && cp <= 0x39) || cp === 0x23 || cp === 0x2a;
}

function isRegionalIndicator(cp: number): boolean {
  return cp >= REGIONAL_INDICATOR_START && cp <= REGIONAL_INDICATOR_END;
}

function isSkinTone(cp: number): boolean {
  return cp >= SKIN_TONE_START && cp <= SKIN_TONE_END;
}

function isEmojiModifierBase(cp: number): boolean {
  return RE_EMOJI_MODIFIER_BASE.test(String.fromCodePoint(cp));
}

/** 解析一个 emoji 元素；成功返回下一个开始下标，失败返回 -1。 */
function consumeEmojiElement(raw: string, start: number): number {
  const len = raw.length;
  if (start >= len) {
    return -1;
  }
  const cp = raw.codePointAt(start) as number;
  const i = start + codeUnitCount(cp);

  // 1) keycap：[0-9#*] + optional FE0F + 20E3
  if (isKeycapBase(cp)) {
    let j = i;
    if (j < len && raw.codePointAt(j) === VS16) {
      j += codeUnitCount(VS16);
    }
    if (j < len && raw.codePointAt(j) === KEYCAP_ENCLOSING) {
      return j + codeUnitCount(KEYCAP_ENCLOSING);
    }
    return -1;
  }

  // 2) flag：两个连续 Regional Indicator
  if (isRegionalIndicator(cp)) {
    if (i >= len) {
      return -1;
    }
    const second = raw.codePointAt(i) as number;
    if (!isRegionalIndicator(second)) {
      return -1;
    }
    return i + codeUnitCount(second);
  }

  // 3) 孤立组合符 / 修饰符 / 连接符不是元素起点（必须跟在完整元素后）
  if (cp === VS16 || cp === ZWJ || cp === KEYCAP_ENCLOSING || isSkinTone(cp)) {
    return -1;
  }

  // 4) pictographic 元素
  if (!isPictographic(cp)) {
    return -1;
  }
  let j = i;
  if (j < len && raw.codePointAt(j) === VS16) {
    j += codeUnitCount(VS16);
  }
  if (isEmojiModifierBase(cp) && j < len) {
    const next = raw.codePointAt(j) as number;
    if (isSkinTone(next)) {
      j += codeUnitCount(next);
    }
  }
  // 可选 tag 序列（E0020–E007F）
  while (j < len) {
    const next = raw.codePointAt(j) as number;
    if (next < TAG_START || next > TAG_END) {
      break;
    }
    j += codeUnitCount(next);
  }
  return j;
}

/** 单个 emoji 字符串语法校验（与后端 AssistantFolderService.isValidEmoji 同口径）。 */
export function isValidProjectEmoji(raw: string | null | undefined): boolean {
  if (!raw) {
    return false;
  }
  const len = raw.length;
  let i = 0;
  let parsedAny = false;
  while (i < len) {
    if (parsedAny) {
      const separator = raw.codePointAt(i) as number;
      if (separator !== ZWJ) {
        return false;
      }
      i += codeUnitCount(separator);
      if (i >= len) {
        return false; // 结尾 ZWJ
      }
    }
    const next = consumeEmojiElement(raw, i);
    if (next <= i) {
      return false;
    }
    i = next;
    parsedAny = true;
  }
  return parsedAny;
}

// ------------------------------------------------------------------ 校验 / 规范化

/**
 * 校验并规范化项目图标值（与后端 normalizeIcon 同口径；前端先拦一道，后端仍是最终裁判）。
 * null / 精确空串 → `{ ok: true, value: null, error: null }`（恢复默认文件夹图标），不做 trim。
 */
export function normalizeProjectIcon(raw: string | null | undefined): NormalizedProjectIcon {
  if (raw === null || raw === undefined || raw === '') {
    return { ok: true, value: null, error: null };
  }
  if (typeof raw !== 'string') {
    return { ok: false, value: null, error: PROJECT_ICON_ERROR.emojiBadFormat };
  }
  if (raw.startsWith('lucide:')) {
    if (raw.length > MAX_ICON_LENGTH) {
      return { ok: false, value: null, error: PROJECT_ICON_ERROR.lucideTooLong };
    }
    const key = raw.slice('lucide:'.length);
    if (!key || !LUCIDE_KEY_PATTERN.test(key)) {
      return { ok: false, value: null, error: PROJECT_ICON_ERROR.lucideBadKey };
    }
    if (!LUCIDE_KEY_SET.has(key)) {
      return { ok: false, value: null, error: PROJECT_ICON_ERROR.lucideUnknownKey };
    }
    return { ok: true, value: raw, error: null };
  }
  const codePoints = Array.from(raw).length;
  if (raw.length > MAX_ICON_LENGTH || codePoints > MAX_EMOJI_CODE_POINTS) {
    return { ok: false, value: null, error: PROJECT_ICON_ERROR.emojiTooLong };
  }
  if (!isValidProjectEmoji(raw)) {
    return { ok: false, value: null, error: PROJECT_ICON_ERROR.emojiBadFormat };
  }
  return { ok: true, value: raw, error: null };
}

/** 展示分类：合法 lucide / 合法 emoji / 其余（含非法脏值）一律回退默认文件夹图标。 */
export function classifyProjectIcon(raw: string | null | undefined): ClassifiedProjectIcon {
  const plan = normalizeProjectIcon(raw);
  if (!plan.ok || plan.value === null) {
    return { kind: 'default', value: null, key: null };
  }
  if (plan.value.startsWith('lucide:')) {
    return { kind: 'lucide', value: plan.value, key: plan.value.slice('lucide:'.length) };
  }
  return { kind: 'emoji', value: plan.value, key: null };
}

// ------------------------------------------------------------------ 搜索

function normalizeQuery(query: string | null | undefined): string {
  return String(query ?? '')
    .trim()
    .toLowerCase();
}

function matchesQuery(query: string, fields: Array<string | null | undefined>): boolean {
  for (const field of fields) {
    if (field && String(field).toLowerCase().includes(query)) {
      return true;
    }
  }
  return false;
}

/** 搜索 Lucide 图标：中文关键词 + 中文名 + 英文 key（大小写不敏感；空查询返回全部 73 个）。 */
export function searchLucideIcons(query: string | null | undefined): LucideIconItem[] {
  const q = normalizeQuery(query);
  if (!q) {
    return [...LUCIDE_ICONS];
  }
  return LUCIDE_ICONS.filter((item) => matchesQuery(q, [item.key, item.key.replace(/-/g, ' '), item.name, ...item.keywords]));
}

/** 搜索表情：中文关键词 + 中文名 + 表情本身（空查询返回全部）。 */
export function searchEmoji(query: string | null | undefined): EmojiItem[] {
  const q = normalizeQuery(query);
  if (!q) {
    return EMOJI_GROUPS.flatMap((group) => group.items);
  }
  const out: EmojiItem[] = [];
  for (const group of EMOJI_GROUPS) {
    for (const item of group.items) {
      if (matchesQuery(q, [item.value, item.name, ...item.keywords])) {
        out.push(item);
      }
    }
  }
  return out;
}

/** 按分组返回搜索后的表情（空分组不保留），供弹框在有/无搜索词时统一渲染。 */
export function filterEmojiGroups(query: string | null | undefined): EmojiGroup[] {
  const q = normalizeQuery(query);
  if (!q) {
    return EMOJI_GROUPS.map((group) => ({ ...group, items: [...group.items] }));
  }
  const groups: EmojiGroup[] = [];
  for (const group of EMOJI_GROUPS) {
    const items = group.items.filter((item) => matchesQuery(q, [item.value, item.name, ...item.keywords]));
    if (items.length > 0) {
      groups.push({ ...group, items });
    }
  }
  return groups;
}

// ------------------------------------------------------------------ 弹框选择（清空 / 恢复默认）纯逻辑

export type ProjectIconSelection = string | null;

/** 弹框打开时的初始选择：合法值沿用，空或非法值回退默认（null）。 */
export function initialSelection(icon: string | null | undefined): ProjectIconSelection {
  const plan = normalizeProjectIcon(icon);
  return plan.ok ? plan.value : null;
}

/** 「清空」：只把当前选择清成 null（不关弹框、不修改已保存图标）。 */
export function clearSelection(): ProjectIconSelection {
  return null;
}

/** 「恢复默认」：选择清成 null 后走与应用图标同一条校验/提交流程。 */
export function restoreDefaultPlan(): NormalizedProjectIcon {
  return normalizeProjectIcon(clearSelection());
}
