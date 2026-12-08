<template>
  <div class="session-list-wrap">
    <el-button class="new-chat" :icon="Plus" @click="$emit('create')">新建咨询</el-button>

    <div class="session-list">
      <div v-for="s in sessions" :key="s.id" class="session-item" :class="{ active: s.id === activeId }"
           @click="$emit('select', s)">
        <el-icon class="s-icon"><ChatDotRound /></el-icon>
        <div class="s-main">
          <div class="s-title">{{ s.title }}</div>
          <div class="s-time">{{ formatTime(s.lastTime || s.createTime) }} · {{ rounds(s) }} 轮</div>
        </div>
        <el-icon class="s-del" title="删除会话" @click.stop="$emit('remove', s)"><Delete /></el-icon>
      </div>
      <div v-if="!sessions.length" class="empty-tip">
        还没有咨询记录<br />直接提问即可开始第一轮
      </div>
    </div>
  </div>
</template>

<script setup>
import { ChatDotRound, Delete, Plus } from '@element-plus/icons-vue'

/**
 * 会话列表（纯展示组件）。
 * 桌面端放在左侧栏、移动端放进抽屉，避免同一套列表逻辑写两遍。
 */
defineProps({
  sessions: { type: Array, default: () => [] },
  activeId: { type: [Number, String], default: null }
})

defineEmits(['select', 'remove', 'create'])

function formatTime(time) {
  if (!time) return ''
  return String(time).replace('T', ' ').slice(5, 16)
}

/** 消息条数按"一问一答 = 一轮"折算 */
function rounds(session) {
  return Math.max(1, Math.round((session.messageCount || 0) / 2))
}
</script>

<style scoped>
.session-list-wrap {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 0;
}

.new-chat {
  width: 100%;
  margin-bottom: 12px;
  border-style: dashed;
}

.session-list {
  flex: 1;
  overflow-y: auto;
}

.session-item {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px;
  border-radius: 10px;
  cursor: pointer;
  transition: background 0.15s;
}

.session-item:hover {
  background: #f6f3ef;
}

.session-item.active {
  background: var(--brand-light);
}

.s-icon {
  color: var(--brand);
  flex-shrink: 0;
}

.s-main {
  flex: 1;
  min-width: 0;
}

.s-title {
  font-size: 13px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.s-time {
  font-size: 11px;
  color: var(--ink-3);
  margin-top: 2px;
}

.s-del {
  opacity: 0;
  color: var(--ink-3);
}

.session-item:hover .s-del {
  opacity: 1;
}

/* 移动端没有 hover，删除按钮常驻，避免"看不见点不到" */
@media (max-width: 820px) {
  .s-del {
    opacity: 0.55;
  }
}

.empty-tip {
  color: var(--ink-3);
  font-size: 12px;
  text-align: center;
  padding: 24px 10px;
  line-height: 1.8;
}
</style>
