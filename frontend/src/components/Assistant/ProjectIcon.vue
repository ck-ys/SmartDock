<template>
  <span
    class="pico"
    :class="`is-${info.kind}`"
    :style="boxStyle"
    :title="title || undefined"
    :role="title ? 'img' : undefined"
    :aria-label="title || undefined"
    :aria-hidden="title ? undefined : 'true'"
  >
    <template v-if="info.kind === 'emoji'">{{ info.value }}</template>
    <component :is="lucideComp" v-else-if="info.kind === 'lucide' && lucideComp" :size="size" :stroke-width="1.8" />
    <IconSpan v-else name="folder" :size="size" />
  </span>
</template>

<script setup lang="ts">
/**
 * 项目图标展示件（项目工作区批次 FE-4，Q7-1，2026-12-20）。
 *
 * 统一项目行 / 项目信息卡 / 输入区顶行三处渲染：表情用文本节点（不用 v-html），
 * `lucide:<name>` 用静态映射的 Lucide 组件按 key 渲染（只按需引入 73 个白名单图标），
 * 空 / 非法值回退默认文件夹图标（项目行 / 项目信息卡 / 输入区顶行都只走这一个组件）。
 */
import { computed } from 'vue';
import type { Component } from 'vue';
import {
  Activity,
  AlarmClock,
  Archive,
  Award,
  Bell,
  Book,
  BookOpen,
  Bookmark,
  Box,
  Briefcase,
  Building,
  Calculator,
  Calendar,
  Camera,
  Check,
  Clipboard,
  Clock,
  Cloud,
  Code,
  Coffee,
  Compass,
  Database,
  Download,
  File,
  FileText,
  Filter,
  Flag,
  Folder,
  Gift,
  Globe,
  GraduationCap,
  Hammer,
  Heart,
  Home,
  Image,
  Inbox,
  Key,
  Layers,
  Lightbulb,
  Link,
  List,
  Lock,
  Mail,
  Map,
  MessageCircle,
  Music,
  Package,
  Palette,
  Pen,
  Phone,
  Play,
  Puzzle,
  RefreshCw,
  Rocket,
  Search,
  Server,
  Settings,
  Shield,
  ShoppingCart,
  Sparkles,
  Star,
  Tag,
  Target,
  Terminal,
  Trash2,
  TrendingUp,
  Upload,
  User,
  Users,
  Video,
  Wallet,
  Wrench,
  Zap
} from 'lucide-vue-next';
import { classifyProjectIcon } from './projectIcon';
import IconSpan from './IconSpan.vue';

/** 73 个白名单 key → Lucide 组件（key 集合必须与 projectIcon.ts 的 LUCIDE_KEYS 一致） */
const LUCIDE_COMPONENTS: Record<string, Component> = {
  activity: Activity,
  'alarm-clock': AlarmClock,
  archive: Archive,
  award: Award,
  bell: Bell,
  book: Book,
  'book-open': BookOpen,
  bookmark: Bookmark,
  box: Box,
  briefcase: Briefcase,
  building: Building,
  calculator: Calculator,
  calendar: Calendar,
  camera: Camera,
  check: Check,
  clipboard: Clipboard,
  clock: Clock,
  cloud: Cloud,
  code: Code,
  coffee: Coffee,
  compass: Compass,
  database: Database,
  download: Download,
  file: File,
  'file-text': FileText,
  filter: Filter,
  flag: Flag,
  folder: Folder,
  gift: Gift,
  globe: Globe,
  'graduation-cap': GraduationCap,
  hammer: Hammer,
  heart: Heart,
  home: Home,
  image: Image,
  inbox: Inbox,
  key: Key,
  layers: Layers,
  lightbulb: Lightbulb,
  link: Link,
  list: List,
  lock: Lock,
  mail: Mail,
  map: Map,
  'message-circle': MessageCircle,
  music: Music,
  package: Package,
  palette: Palette,
  pen: Pen,
  phone: Phone,
  play: Play,
  puzzle: Puzzle,
  'refresh-cw': RefreshCw,
  rocket: Rocket,
  search: Search,
  server: Server,
  settings: Settings,
  shield: Shield,
  'shopping-cart': ShoppingCart,
  sparkles: Sparkles,
  star: Star,
  tag: Tag,
  target: Target,
  terminal: Terminal,
  'trash-2': Trash2,
  'trending-up': TrendingUp,
  upload: Upload,
  user: User,
  users: Users,
  video: Video,
  wallet: Wallet,
  wrench: Wrench,
  zap: Zap
};

const props = withDefaults(
  defineProps<{
    icon?: string | null;
    size?: number;
    title?: string;
  }>(),
  { icon: null, size: 16, title: '' }
);

const info = computed(() => classifyProjectIcon(props.icon));
const lucideComp = computed<Component | null>(() =>
  info.value.kind === 'lucide' && info.value.key ? (LUCIDE_COMPONENTS[info.value.key] ?? null) : null
);
const boxStyle = computed(() => {
  const px = `${props.size}px`;
  if (info.value.kind === 'emoji') {
    return { width: px, height: px, fontSize: px, lineHeight: 1 };
  }
  return { width: px, height: px };
});
</script>

<style lang="scss" scoped>
.pico {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  width: 16px;
  height: 16px;
  line-height: 1;
  vertical-align: -0.125em;

  &.is-default,
  &.is-lucide {
    color: var(--dcs-text-secondary);
  }
  &.is-emoji {
    white-space: nowrap;
  }
}
</style>
