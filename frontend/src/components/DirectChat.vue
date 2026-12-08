<template>
  <div class="dm-wrap">
    <!-- 会话列表 -->
    <aside class="dm-list">
      <div class="dm-list-head">
        <span>会话列表</span>
        <el-button text size="small" :icon="Refresh" :loading="listLoading" @click="loadConversations">刷新</el-button>
      </div>
      <div v-if="!listLoading && !conversations.length" class="dm-empty-list">
        <el-empty :description="emptyHint" :image-size="64" />
      </div>
      <div v-else class="dm-items">
        <button v-for="c in conversations" :key="c.id" type="button" class="dm-item"
                :class="{ active: c.id === activeId }" @click="select(c)">
          <div class="dm-item-top">
            <span class="dm-peer">{{ c.peerName }}</span>
            <span class="dm-time">{{ shortTime(c.lastMessageAt || c.createTime) }}</span>
          </div>
          <div class="dm-item-bottom">
            <span class="dm-preview">{{ c.lastMessage || '暂无消息' }}</span>
            <span v-if="c.unread > 0" class="dm-unread">{{ c.unread > 99 ? '99+' : c.unread }}</span>
          </div>
          <div class="dm-title">咨询：{{ c.title || '店铺商品' }}</div>
        </button>
      </div>
    </aside>

    <!-- 消息区 -->
    <section class="dm-main">
      <template v-if="active">
        <div class="dm-head">
          <div>
            <h3>{{ active.peerName }}</h3>
            <p>{{ active.title ? '咨询：' + active.title : '一对一私聊' }} · {{ active.selfRole === 'MERCHANT' ? '商家身份' : '业主身份' }}</p>
          </div>
          <el-tag size="small" type="success" effect="plain">{{ active.status === 'OPEN' ? '进行中' : '已关闭' }}</el-tag>
        </div>

        <div ref="scrollRef" class="dm-messages">
          <div v-if="!messages.length" class="dm-no-msg">还没有消息，发送第一条咨询吧</div>
          <div v-for="m in messages" :key="m.id" class="dm-row" :class="{ mine: m.mine }">
            <div class="dm-bubble">
              <div class="dm-bubble-meta">{{ m.mine ? '我' : active.peerName }} · {{ fmtTime(m.createTime) }}</div>
              <div class="dm-bubble-text">{{ m.content }}</div>
            </div>
          </div>
        </div>

        <div class="dm-composer">
          <el-input v-model="input" type="textarea" :rows="2" resize="none" maxlength="1000" show-word-limit
                    placeholder="输入消息，Enter 发送 / Shift+Enter 换行"
                    @keydown.enter.exact.prevent="send" />
          <el-button type="primary" :loading="sending" :disabled="!input.trim()" @click="send">
            发送消息
          </el-button>
        </div>
      </template>
      <div v-else class="dm-placeholder">
        <el-empty :description="conversations.length ? '从左侧选择一个会话开始沟通' : emptyHint" :image-size="90" />
        <p class="dm-hint">在商城的商品详情或商家卡片点击「联系商家」即可发起会话</p>
      </div>
    </section>
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'
import { dmConversation, dmConversations, dmMessages, dmSend } from '@/api'

/**
 * V2.9 业主-商家一对一私聊通用组件。
 * 业主端（/messages）与商家端（/merchant/messages）共用同一组件与同一组接口，
 * 角色、会话归属、未读数全部由后端按登录态计算，前端不传任何身份参数。
 */
const props = defineProps({
  initialConversationId: { type: [Number, String], default: null },
  emptyHint: { type: String, default: '暂无会话' },
  merchantSide: { type: Boolean, default: false }
})

const conversations = ref([])
const activeId = ref(null)
const messages = ref([])
const input = ref('')
const listLoading = ref(false)
const sending = ref(false)
const scrollRef = ref()
let timer = null
let tick = 0

const active = computed(() => conversations.value.find((c) => c.id === activeId.value) || null)

async function loadConversations(preferId = null) {
  listLoading.value = true
  try {
    conversations.value = (await dmConversations()) || []
    const wanted = Number(preferId ?? props.initialConversationId) || null
    if (wanted && !conversations.value.some((c) => c.id === wanted)) {
      // 刚由商城发起、尚未产生消息时列表可能未刷新，补查一次会话详情
      try {
        const one = await dmConversation(wanted)
        if (one) conversations.value.unshift(one)
      } catch (e) { /* 越权或不存在时忽略 */ }
    }
    if (!activeId.value || !conversations.value.some((c) => c.id === activeId.value)) {
      const target = wanted && conversations.value.some((c) => c.id === wanted)
        ? wanted : (conversations.value[0]?.id ?? null)
      await select(target)
    }
  } finally {
    listLoading.value = false
  }
}

async function select(idOrConv) {
  const id = typeof idOrConv === 'object' ? idOrConv?.id : idOrConv
  activeId.value = id ?? null
  messages.value = []
  if (id == null) return
  await loadMessages(true)
}

async function loadMessages(initial = false) {
  if (!activeId.value) return
  try {
    messages.value = (await dmMessages(activeId.value)) || []
    await nextTick()
    scrollBottom()
    if (initial) {
      // 读取消息会清未读，顺手刷新列表徽标
      dmConversations().then((list) => { conversations.value = list || [] }).catch(() => {})
    }
  } catch (e) {
    if (initial) ElMessage.error(e.message || '读取消息失败')
  }
}

function scrollBottom() {
  const el = scrollRef.value
  if (el) el.scrollTop = el.scrollHeight
}

async function send() {
  const text = input.value.trim()
  if (!text || !activeId.value || sending.value) return
  sending.value = true
  try {
    const msg = await dmSend(activeId.value, { content: text })
    messages.value.push(msg)
    input.value = ''
    await nextTick()
    scrollBottom()
    dmConversations().then((list) => { conversations.value = list || [] }).catch(() => {})
  } catch (e) {
    ElMessage.error(e.message || '发送失败')
  } finally {
    sending.value = false
  }
}

function shortTime(v) {
  if (!v) return ''
  const s = String(v).replace('T', ' ')
  return s.length > 16 ? s.slice(5, 16) : s
}

function fmtTime(v) {
  return v ? String(v).replace('T', ' ').slice(0, 19) : ''
}

watch(() => props.initialConversationId, (v) => {
  if (v != null) loadConversations(v)
})

onMounted(() => {
  loadConversations()
  // 3 秒轮询当前会话消息，9 秒刷新会话列表，保证两端收发可见
  timer = setInterval(() => {
    tick += 1
    if (activeId.value) loadMessages(false)
    if (tick % 3 === 0) {
      dmConversations().then((list) => { conversations.value = list || [] }).catch(() => {})
    }
  }, 3000)
})

onBeforeUnmount(() => {
  if (timer) clearInterval(timer)
})
</script>

<style scoped>
.dm-wrap {
  display: grid; grid-template-columns: 282px 1fr; gap: 14px;
  height: min(660px, calc(100vh - 190px)); min-height: 420px;
}
.dm-list, .dm-main {
  background: #fff; border: 1px solid var(--line); border-radius: var(--radius); overflow: hidden;
}
.dm-list { display: flex; flex-direction: column; }
.dm-list-head {
  display: flex; align-items: center; justify-content: space-between;
  padding: 12px 14px; border-bottom: 1px solid var(--line);
  font-size: 13.5px; font-weight: 600; color: var(--ink);
}
.dm-items { overflow-y: auto; flex: 1; }
.dm-empty-list { padding-top: 30px; }
.dm-item {
  width: 100%; text-align: left; border: none; border-bottom: 1px solid #f1efec;
  background: #fff; padding: 11px 14px; cursor: pointer; transition: background 0.15s;
}
.dm-item:hover { background: #faf8f5; }
.dm-item.active { background: #fdf3e8; border-left: 3px solid var(--brand); }
.dm-item-top, .dm-item-bottom { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.dm-peer { font-size: 13.5px; font-weight: 600; color: var(--ink); }
.dm-time { font-size: 11px; color: var(--ink-3); flex-shrink: 0; }
.dm-preview {
  margin-top: 4px; font-size: 12px; color: var(--ink-3); overflow: hidden;
  text-overflow: ellipsis; white-space: nowrap; max-width: 200px;
}
.dm-unread {
  flex-shrink: 0; min-width: 18px; height: 18px; padding: 0 5px; border-radius: 9px;
  background: #c2410c; color: #fff; font-size: 11px; line-height: 18px; text-align: center;
}
.dm-title { margin-top: 4px; font-size: 11px; color: #9a8570; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

.dm-main { display: flex; flex-direction: column; }
.dm-head {
  display: flex; align-items: center; justify-content: space-between;
  padding: 12px 16px; border-bottom: 1px solid var(--line);
}
.dm-head h3 { margin: 0; font-size: 15px; color: var(--ink); }
.dm-head p { margin: 3px 0 0; font-size: 11.5px; color: var(--ink-3); }
.dm-messages { flex: 1; overflow-y: auto; padding: 16px; background: #fbfaf8; }
.dm-no-msg { text-align: center; font-size: 12.5px; color: var(--ink-3); padding: 24px 0; }
.dm-row { display: flex; margin-bottom: 12px; }
.dm-row.mine { justify-content: flex-end; }
.dm-bubble {
  max-width: 72%; padding: 8px 12px; border-radius: 10px;
  background: #fff; border: 1px solid var(--line); box-shadow: 0 1px 2px rgba(0, 0, 0, 0.03);
}
.dm-row.mine .dm-bubble { background: #f6e7d5; border-color: #e8d0b4; }
.dm-bubble-meta { font-size: 10.5px; color: var(--ink-3); margin-bottom: 3px; }
.dm-bubble-text { font-size: 13px; line-height: 1.7; color: var(--ink); white-space: pre-wrap; word-break: break-word; }
.dm-composer {
  display: flex; align-items: flex-end; gap: 10px; padding: 12px 14px; border-top: 1px solid var(--line);
}
.dm-composer :deep(.el-textarea__inner) { font-size: 13px; }
.dm-placeholder { flex: 1; display: flex; flex-direction: column; align-items: center; justify-content: center; }
.dm-hint { font-size: 12px; color: var(--ink-3); margin-top: -8px; }

@media (max-width: 760px) {
  .dm-wrap { grid-template-columns: 1fr; height: auto; min-height: 0; }
  .dm-list { max-height: 210px; }
  .dm-main { min-height: 420px; }
}
</style>
