<template>
  <div class="chat-page">
    <!-- 左侧：会话列表（移动端改为抽屉，见下方 el-drawer） -->
    <aside class="sidebar">
      <div class="brand">
        <div class="brand-logo">家</div>
        <div>
          <div class="brand-name">家装规范助手</div>
          <div class="brand-sub">RAG 知识库问答</div>
        </div>
      </div>

      <SessionList :sessions="sessions" :active-id="sessionId" @create="newChat" @select="openSession"
                   @remove="removeSession" />

      <div class="sidebar-footer">
        <el-button text :icon="User" class="profile-link" @click="router.push('/profile')">个人中心</el-button>
        <span class="footer-tip">回答仅依据知识库规范条文</span>
      </div>
    </aside>

    <!-- 移动端会话抽屉：窄屏下侧栏隐藏，从顶栏汉堡按钮唤出 -->
    <el-drawer v-model="drawerVisible" direction="ltr" size="82%" :with-header="false" class="session-drawer">
      <div class="drawer-inner">
        <div class="brand">
          <div class="brand-logo">家</div>
          <div>
            <div class="brand-name">家装规范助手</div>
            <div class="brand-sub">RAG 知识库问答</div>
          </div>
        </div>
        <SessionList :sessions="sessions" :active-id="sessionId" @create="onDrawerCreate" @select="onDrawerSelect"
                     @remove="removeSession" />
        <el-button text :icon="User" class="drawer-profile" @click="goProfile">个人中心</el-button>
      </div>
    </el-drawer>

    <!-- 右侧：对话区 -->
    <main class="main">
      <header class="topbar">
        <div class="topbar-left">
          <el-button class="hamburger" text :icon="Menu" aria-label="打开历史会话" @click="drawerVisible = true" />
          <div>
            <div class="topbar-title">{{ currentTitle }}</div>
            <div class="topbar-sub">回答基于已入库的家装国标与施工规范，支持展开原文核对</div>
          </div>
        </div>
        <div class="topbar-actions">
          <button type="button" class="nav-btn" @click="router.push('/hall')">
            <el-icon><Coordinate /></el-icon>问答大厅
          </button>
          <button type="button" class="nav-btn" @click="router.push('/favorites')">
            <el-icon><Star /></el-icon>我的收藏
          </button>
          <el-tag v-if="store.isAdmin" effect="plain" class="admin-tag" @click="router.push('/admin/dashboard')">
            进入后台
          </el-tag>
          <!-- 账号菜单：个人中心 / 管理后台 / 退出登录，桌面与移动端都常驻在右上角 -->
          <UserMenu />
        </div>
      </header>

      <div ref="scrollRef" class="messages">
        <!-- 空状态：给出可点击的示例问题，降低使用门槛 -->
        <div v-if="!messages.length && !sending" class="welcome">
          <div class="welcome-icon">🏠</div>
          <h2>装修规范，问我就好</h2>
          <p>例如：卫生间防水要做多高？闭水试验需要多久？墙面空鼓怎么验收？</p>
          <div class="samples">
            <div v-for="q in samples" :key="q" class="sample" @click="askQuestion(q)">{{ q }}</div>
          </div>
          <p class="disclaimer">
            系统仅依据知识库中的规范条文回答，检索不到时会明确告知，不会编造标准编号。
          </p>
        </div>

        <div v-for="(m, idx) in messages" :key="idx" class="msg" :class="m.role">
          <div v-if="m.role === 'assistant'" class="msg-avatar ai">规</div>
          <div class="msg-body">
            <div class="bubble" :class="m.role">
              <div v-if="m.role === 'assistant' && m.model === 'hot-web'" class="hot-banner">
                <el-icon><InfoFilled /></el-icon>
                联网热点模式：以下内容为互联网公开回答的汇总，仅供参考，非国家标准
              </div>
              <div v-if="m.role === 'assistant'" class="answer-text" v-html="renderAnswer(m.content)"></div>
              <div v-else class="answer-text">{{ m.content }}</div>
            </div>
            <SourceList v-if="m.role === 'assistant'" :sources="m.sources || []" />
            <SkillCard v-if="m.role === 'assistant' && m.skillCard" :card="m.skillCard" @open="openSkill" />
            <ProductCards v-if="m.role === 'assistant'" :products="m.products" :message-id="m.id"
                          :question="questionFor(idx, m)" />
            <div v-if="m.role === 'assistant' && m.id" class="answer-actions">
              <button type="button" class="aa-btn" :class="{ on: favedIds.has(m.id) }" @click="toggleFav(m)">
                <el-icon><Star /></el-icon>{{ favedIds.has(m.id) ? '已收藏' : '收藏' }}
              </button>
              <button v-if="(m.sources || []).length" type="button" class="aa-btn" @click="openPublish(m)">
                <el-icon><Share /></el-icon>公开到大厅
              </button>
            </div>
            <div v-if="m.role === 'assistant' && m.latencyMs" class="msg-meta">
              耗时 {{ (m.latencyMs / 1000).toFixed(1) }}s
              <el-tag v-if="m.model === 'hot-web'" size="small" type="warning" effect="plain" class="cache-tag">联网热点</el-tag>
              <el-tag v-else size="small" type="success" effect="plain" class="cache-tag">国标溯源</el-tag>
              <el-tag v-if="m.cached" size="small" type="success" effect="plain" class="cache-tag">缓存命中</el-tag>
            </div>
            <!-- 追问建议：只在最新一条回答下展示，避免历史消息重复堆叠问题胶囊 -->
            <div v-if="m.role === 'assistant' && m.suggestions && m.suggestions.length && idx === lastAssistantIndex"
                 class="followups">
              <div class="followups-label">接着问</div>
              <div class="followup-list">
                <button v-for="(q, qi) in m.suggestions" :key="qi" type="button" class="followup-item"
                        :disabled="sending" @click="askQuestion(q)">
                  {{ q }}
                </button>
              </div>
            </div>
          </div>
          <div v-if="m.role === 'user'" class="msg-avatar me">{{ store.displayName.slice(0, 1) }}</div>
        </div>

        <div v-if="sending" class="msg assistant">
          <div class="msg-avatar ai">规</div>
          <div class="msg-body">
            <div class="bubble assistant thinking">
              <span class="dot"></span><span class="dot"></span><span class="dot"></span>
              <span class="thinking-text">{{ thinkingText }}</span>
            </div>
          </div>
        </div>
      </div>

      <footer class="composer">
        <el-input v-model="input" type="textarea" :rows="2" resize="none" maxlength="500" show-word-limit
                  :placeholder="qaMode === 'hot'
                    ? '问问大家装修经验，例如：全屋定制坑多吗？（联网汇总互联网观点，非国标）'
                    : '描述你的装修疑问，例如：卫生间防水层高度有什么要求？（Enter 发送，Shift+Enter 换行）'"
                  @keydown.enter.exact.prevent="send" />
        <div class="composer-actions">
          <div class="mode-bar">
            <el-radio-group v-model="qaMode" size="small" class="mode-switch">
              <el-radio-button value="standard">国标溯源</el-radio-button>
              <el-radio-button value="hot">联网热点</el-radio-button>
            </el-radio-group>
            <el-switch v-if="hasHouse && qaMode === 'standard'" v-model="useHouse"
                       active-text="结合我的房屋" size="small" class="house-switch" />
          </div>
          <span class="tip">{{ qaMode === 'hot' ? '联网内容仅供参考，请以国家标准为准' : '回答仅供参考，施工前请由具备资质的单位复核' }}</span>
          <el-button type="primary" :loading="sending" :disabled="!input.trim()" @click="send" :icon="Promotion">
            发送
          </el-button>
        </div>
      </footer>
    </main>

    <!-- 公开到大厅：默认匿名，管理员审核通过后才展示 -->
    <el-dialog v-model="publishVisible" title="公开到问答大厅" width="min(460px, 92vw)">
      <p class="publish-tip">
        公开后其他业主可以看到这条问答及其规范引用，需要管理员审核通过才会展示。
        你可以选择匿名，前台只会显示「业主 #编号」。
      </p>
      <el-form label-width="72px">
        <el-form-item label="分类">
          <el-select v-model="publishForm.category" placeholder="选择装修阶段（可选）" clearable style="width: 100%">
            <el-option v-for="c in hallCategories" :key="c" :label="c" :value="c" />
          </el-select>
        </el-form-item>
        <el-form-item label="匿名">
          <el-switch v-model="publishForm.anonymous" active-text="匿名展示" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="publishVisible = false">取消</el-button>
        <el-button type="primary" :loading="publishing" @click="submitPublish">提交审核</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { InfoFilled, Menu, Promotion, Share, Star, User, Coordinate } from '@element-plus/icons-vue'
import {
  addFavorite,
  ask,
  askStream,
  deleteSession,
  myHouses,
  mySessions,
  pageFavorites,
  publishToHall,
  removeFavoriteByTarget,
  sessionMessages
} from '@/api'
import { useUserStore } from '@/stores/user'
import SourceList from '@/components/SourceList.vue'
import SessionList from '@/components/SessionList.vue'
import SkillCard from '@/components/SkillCard.vue'
import ProductCards from '@/components/ProductCards.vue'
import UserMenu from '@/components/UserMenu.vue'

const route = useRoute()
const router = useRouter()
const store = useUserStore()

const sessions = ref([])
const sessionId = ref(null)
const messages = ref([])
const input = ref('')
const sending = ref(false)
const scrollRef = ref()
/** 移动端会话抽屉开关（桌面端侧栏常驻，不依赖此状态） */
const drawerVisible = ref(false)

/* ---------- V2.5：双模式 + 我的房屋 ---------- */
/** 问答模式：standard 国标溯源（默认）/ hot 联网热点，选择持久化 */
const qaMode = ref(localStorage.getItem('qa_mode') || 'standard')
watch(qaMode, (v) => localStorage.setItem('qa_mode', v))
/** 是否把"我的房屋"档案注入回答上下文（仅在登记过房屋且国标模式下显示） */
const useHouse = ref(localStorage.getItem('qa_house') === '1')
watch(useHouse, (v) => localStorage.setItem('qa_house', v ? '1' : '0'))
const hasHouse = ref(false)
/** 提问载荷：两种模式的公共参数 */
function askPayload(question) {
  return {
    sessionId: sessionId.value,
    question,
    mode: qaMode.value,
    useHouse: qaMode.value === 'standard' && useHouse.value
  }
}
const thinkingText = computed(() => qaMode.value === 'hot'
  ? '正在搜索互联网热门回答并汇总…'
  : '正在检索规范条文并生成回答…')

const samples = [
  '卫生间防水层从地面延伸至墙面，高度有什么要求？',
  '闭水试验要持续多长时间，怎么判定合格？',
  '承重墙能不能开槽走线？',
  '墙面抹灰空鼓如何验收？'
]

/** 我已收藏的回答 ID 集合：一次性拉回，避免每条消息都问一次接口 */
const favedIds = ref(new Set())
/** 公开到大厅的弹窗状态 */
const publishVisible = ref(false)
const publishing = ref(false)
const publishTarget = ref(null)
const publishForm = ref({ category: '', anonymous: true })
const hallCategories = ['水电', '防水', '瓦工', '木工', '油漆', '验收', '其他']

const currentTitle = computed(() => {
  const s = sessions.value.find((x) => x.id === sessionId.value)
  return s ? s.title : '新的咨询'
})

/** 最后一条 assistant 消息的下标：追问胶囊只挂在它下面，历史回答不重复展示 */
const lastAssistantIndex = computed(() => {
  for (let i = messages.value.length - 1; i >= 0; i--) {
    if (messages.value[i].role === 'assistant') return i
  }
  return -1
})

onMounted(async () => {
  if (!store.permissions.length) {
    await store.loadPermissions()
  }
  await loadSessions()
  try {
    const houses = await myHouses()
    hasHouse.value = (houses || []).length > 0
  } catch (e) {
    // 房屋状态是开关显隐依据，拉取失败只是隐藏开关，不影响问答
  }
  // 从「个人中心 - 继续咨询」跳转过来时，自动打开对应会话
  await openSessionFromQuery()
  await loadFavorites()
  // 大厅「一键同问」：带着问题跳过来，直接发起提问
  const preset = route.query.q
  if (preset) {
    router.replace({ path: '/' })
    await askQuestion(String(preset))
  }
})

// 已在问答页时再次点击"继续提问"（只有 query 变化），同样切换会话
watch(() => route.query.session, () => openSessionFromQuery())
watch(() => route.query.q, (q) => {
  if (q) askQuestion(String(q))
})

async function loadFavorites() {
  try {
    const res = await pageFavorites({ current: 1, size: 200, targetType: 'MESSAGE' })
    favedIds.value = new Set((res.records || []).map((r) => r.targetId))
  } catch (e) {
    // 收藏状态是装饰性信息，拉取失败不影响问答
  }
}

/** 收藏/取消收藏单条回答 */
async function toggleFav(m) {
  if (!m.id) {
    ElMessage.info('这条回答还没有保存，请稍后重试')
    return
  }
  try {
    if (favedIds.value.has(m.id)) {
      await removeFavoriteByTarget('MESSAGE', m.id)
      favedIds.value.delete(m.id)
    } else {
      await addFavorite({ targetType: 'MESSAGE', targetId: m.id })
      favedIds.value.add(m.id)
      ElMessage.success('已收藏，可在「我的收藏」查看')
    }
  } catch (e) {
    ElMessage.warning(e.message || '操作失败')
  }
}

function openPublish(m) {
  publishTarget.value = m
  publishForm.value = { category: '', anonymous: true }
  publishVisible.value = true
}

async function submitPublish() {
  if (!publishTarget.value) return
  publishing.value = true
  try {
    await publishToHall({
      messageId: publishTarget.value.id,
      category: publishForm.value.category || null,
      anonymous: publishForm.value.anonymous
    })
    publishVisible.value = false
    ElMessage.success('已提交，管理员审核通过后会出现在大厅')
  } catch (e) {
    ElMessage.warning(e.message || '提交失败')
  } finally {
    publishing.value = false
  }
}

async function openSessionFromQuery() {
  const id = Number(route.query.session)
  if (!id) return
  const target = sessions.value.find((s) => s.id === id)
  if (target && target.id !== sessionId.value) {
    await openSession(target)
  }
}

async function loadSessions() {
  sessions.value = await mySessions()
}

function newChat() {
  sessionId.value = null
  messages.value = []
  input.value = ''
}

async function openSession(s) {
  sessionId.value = s.id
  messages.value = await sessionMessages(s.id)
  scrollToBottom()
}

/** 抽屉里的三个动作：进入会话、新建、去个人中心，都要顺手关掉抽屉 */
function onDrawerSelect(s) {
  drawerVisible.value = false
  openSession(s)
}

function onDrawerCreate() {
  drawerVisible.value = false
  newChat()
}

function goProfile() {
  drawerVisible.value = false
  router.push('/profile')
}

async function removeSession(s) {
  await ElMessageBox.confirm(`确定删除会话「${s.title}」吗？`, '删除会话', {
    type: 'warning',
    confirmButtonText: '删除',
    cancelButtonText: '取消'
  })
  await deleteSession(s.id)
  if (sessionId.value === s.id) newChat()
  await loadSessions()
  ElMessage.success('已删除')
}

function send() {
  askQuestion(input.value)
}

async function askQuestion(text) {
  const question = (text || '').trim()
  if (!question || sending.value) return
  messages.value.push({ role: 'user', content: question })
  input.value = ''
  sending.value = true
  scrollToBottom()
  // 先插入一条空的助手消息，流式过程中逐字填充
  const assistantMsg = {
    role: 'assistant', id: null, content: '', sources: [],
    suggestions: [], skillCard: null, products: null, streaming: true
  }
  messages.value.push(assistantMsg)
  let received = false
  try {
    const data = await askStream(askPayload(question), {
      sources: (s) => { assistantMsg.sources = s || []; scrollToBottom() },
      delta: (d) => { received = true; assistantMsg.content += d; scrollToBottom() },
      skill: (c) => { assistantMsg.skillCard = c || null; scrollToBottom() },
      // V2.8：SSE products 事件（商品卡数组），到达即实时渲染
      products: (list) => { assistantMsg.products = list || []; scrollToBottom() }
    })
    sessionId.value = data.sessionId
    Object.assign(assistantMsg, {
      // 带上数据库主键，收藏/公开大厅都需要它
      id: data.messageId,
      content: data.answer,
      sources: data.sources || [],
      suggestions: data.suggestions || [],
      latencyMs: data.latencyMs,
      model: data.model,
      noHit: data.noHit,
      cached: data.cached,
      skillCard: data.skillCard || assistantMsg.skillCard || null,
      // done 兜底：优先 SSE products 事件，其次完整 AnswerView 的 products；拒答(noHit)时后端不给，保持空
      products: assistantMsg.products ?? data.products ?? [],
      streaming: false
    })
    await loadSessions()
    scrollToBottom()
  } catch (e) {
    if (!received) {
      // 回退到非流式接口重试一次
      messages.value.pop()
      try {
        const data = await ask(askPayload(question))
        sessionId.value = data.sessionId
        Object.assign(assistantMsg, {
          id: data.messageId, content: data.answer, sources: data.sources || [],
          suggestions: data.suggestions || [], latencyMs: data.latencyMs,
          model: data.model, noHit: data.noHit, cached: data.cached,
          skillCard: data.skillCard || null, products: data.products || [], streaming: false
        })
        messages.value.push(assistantMsg)
        await loadSessions()
        scrollToBottom()
        return
      } catch (e2) {
        // 两条路都失败，保留用户问题便于重试
        messages.value.pop()
        messages.value.push({
          role: 'assistant',
          content: '抱歉，本次回答生成失败：' + (e2.message || '请稍后重试'),
          sources: []
        })
        return
      }
    }
    // 已经流出一部分后中断：展示已生成内容并标注中断
    assistantMsg.streaming = false
    assistantMsg.content += '\n\n（生成中断：' + (e.message || '网络异常') + '）'
  } finally {
    sending.value = false
    scrollToBottom()
  }
}

/** 商品卡片埋点用的提问文本：优先消息自带 question，否则回溯到该轮相邻的 user 消息 */
function questionFor(idx, m) {
  if (m.question) return m.question
  for (let i = idx - 1; i >= 0; i--) {
    const prev = messages.value[i]
    if (prev.role === 'user') return prev.content || ''
  }
  return ''
}

/** V2.7：点技能卡片带原问题跳到技能广场，自动识别参数并生成报告 */
function openSkill(card) {
  router.push({
    path: '/skills',
    query: { skill: card.code, question: card.question || '', auto: '1' }
  })
}

function scrollToBottom() {
  nextTick(() => {
    if (scrollRef.value) {
      scrollRef.value.scrollTop = scrollRef.value.scrollHeight
    }
  })
}

/** 转义 HTML 后高亮 [n] 引用标记，避免 XSS */
function renderAnswer(text) {
  if (!text) return ''
  const escaped = text
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
  // 历史消息里可能还存着 Markdown 标记（新回答后端已清理），渲染时兜底：
  // 成对 **x** 渲染为加粗、残余孤立 ** 删除、行首 # 标题转为加粗
  const markdownFree = escaped
    .replace(/\*\*([^*\n]+?)\*\*/g, '<strong>$1</strong>')
    .replace(/\*\*/g, '')
    .replace(/^#{1,6}\s+(.+)$/gm, '<strong>$1</strong>')
  return markdownFree.replace(/\[(\d+)]/g, '<span class="cite">[$1]</span>')
}
</script>

<style scoped>
.chat-page {
  display: flex;
  height: 100vh;
  background: #f7f6f4;
}

/* ---------------- 侧栏 ---------------- */
.sidebar {
  width: 268px;
  flex-shrink: 0;
  background: #fff;
  border-right: 1px solid var(--line);
  display: flex;
  flex-direction: column;
  padding: 16px 12px;
}

.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 4px 6px 16px;
}

.brand-logo {
  width: 36px;
  height: 36px;
  border-radius: 10px;
  background: linear-gradient(135deg, #b9722f, #d89a5b);
  color: #fff;
  font-weight: 700;
  display: flex;
  align-items: center;
  justify-content: center;
}

.brand-name {
  font-weight: 600;
  font-size: 15px;
}

.brand-sub {
  font-size: 11px;
  color: var(--ink-3);
}

.sidebar-footer {
  border-top: 1px solid var(--line);
  margin-top: 10px;
  padding-top: 10px;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.profile-link {
  justify-content: flex-start;
  width: 100%;
  font-size: 12.5px;
}

.footer-tip {
  font-size: 10.5px;
  color: var(--ink-3);
  padding-left: 10px;
}

/* 抽屉内布局 */
.drawer-inner {
  display: flex;
  flex-direction: column;
  height: 100%;
  padding: 4px 6px 8px;
}

.drawer-profile {
  margin-top: 8px;
  border-top: 1px solid var(--line);
  border-radius: 0;
  padding-top: 10px;
  justify-content: flex-start;
  width: 100%;
}

/* ---------------- 主区 ---------------- */
.main {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.topbar {
  height: 66px;
  flex-shrink: 0;
  padding: 0 26px;
  background: #fff;
  border-bottom: 1px solid var(--line);
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.topbar-title {
  font-size: 15px;
  font-weight: 600;
}

.topbar-sub {
  font-size: 12px;
  color: var(--ink-3);
  margin-top: 2px;
}

.admin-tag {
  cursor: pointer;
}

.topbar-left {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.topbar-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
}

/* 顶栏的两个常驻入口：大厅 / 收藏，文字在窄屏隐藏只留图标 */
.nav-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: 1px solid var(--line);
  background: #fff;
  border-radius: 16px;
  padding: 5px 12px;
  font-size: 12.5px;
  color: var(--ink-2);
  cursor: pointer;
  transition: all 0.15s;
}

.nav-btn:hover {
  border-color: var(--brand);
  color: var(--brand-dark);
  background: var(--brand-light);
}

/* 回答下方的低频动作：默认弱化，hover 时才明显，避免干扰阅读 */
.answer-actions {
  display: flex;
  gap: 6px;
  margin-top: 6px;
  opacity: 0.55;
  transition: opacity 0.15s;
}

.msg:hover .answer-actions {
  opacity: 1;
}

.aa-btn {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  border: none;
  background: transparent;
  color: var(--ink-3);
  font-size: 12px;
  padding: 3px 7px;
  border-radius: 6px;
  cursor: pointer;
}

.aa-btn:hover {
  background: var(--brand-light);
  color: var(--brand-dark);
}

.aa-btn.on {
  color: var(--brand);
  font-weight: 600;
}

.publish-tip {
  margin: 0 0 14px;
  font-size: 12.5px;
  line-height: 1.7;
  color: var(--ink-2);
  background: #faf9f7;
  border-left: 3px solid var(--brand-light);
  padding: 8px 12px;
  border-radius: 4px;
}

/* 汉堡按钮仅窄屏出现（桌面端侧栏常驻，不需要） */
.hamburger {
  display: none;
}

/* ---------------- 追问建议 ---------------- */
.followups {
  margin-top: 10px;
}

.followups-label {
  font-size: 11.5px;
  color: var(--ink-3);
  margin-bottom: 6px;
}

.followup-list {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.followup-item {
  max-width: 100%;
  padding: 7px 12px;
  font-size: 12.5px;
  line-height: 1.5;
  text-align: left;
  color: var(--brand);
  background: var(--brand-light);
  border: 1px solid transparent;
  border-radius: 14px;
  cursor: pointer;
  transition: all 0.15s;
}

.followup-item:hover:not(:disabled) {
  border-color: var(--brand);
  background: #fff;
  transform: translateY(-1px);
}

.followup-item:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.messages {
  flex: 1;
  overflow-y: auto;
  padding: 24px 8%;
}

.welcome {
  max-width: 620px;
  margin: 6vh auto 0;
  text-align: center;
}

.welcome-icon {
  font-size: 44px;
}

.welcome h2 {
  margin: 12px 0 8px;
  font-size: 22px;
}

.welcome p {
  color: var(--ink-2);
  font-size: 13.5px;
  line-height: 1.8;
}

.samples {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
  margin: 22px 0 16px;
}

.sample {
  background: #fff;
  border: 1px solid var(--line);
  border-radius: 10px;
  padding: 12px 14px;
  font-size: 13px;
  text-align: left;
  cursor: pointer;
  transition: all 0.15s;
}

.sample:hover {
  border-color: var(--brand);
  box-shadow: var(--shadow);
  transform: translateY(-1px);
}

.disclaimer {
  font-size: 12px !important;
  color: var(--ink-3) !important;
}

.msg {
  display: flex;
  gap: 10px;
  margin-bottom: 22px;
}

.msg.user {
  justify-content: flex-end;
}

.msg-avatar {
  width: 34px;
  height: 34px;
  border-radius: 10px;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 13px;
  color: #fff;
}

.msg-avatar.ai {
  background: linear-gradient(135deg, #8a5320, #c98a4b);
}

.msg-avatar.me {
  background: #4e5969;
}

.msg-body {
  max-width: 76%;
}

.bubble {
  padding: 12px 15px;
  border-radius: 12px;
  font-size: 14.5px;
}

.bubble.assistant {
  background: #fff;
  border: 1px solid var(--line);
  border-top-left-radius: 4px;
}

.bubble.user {
  background: var(--brand);
  color: #fff;
  border-top-right-radius: 4px;
}

.bubble.user .answer-text {
  color: #fff;
}

.msg-meta {
  font-size: 11.5px;
  color: var(--ink-3);
  margin-top: 6px;
}

.cache-tag {
  margin-left: 6px;
}

/* V2.5：联网热点模式的显著提示条（与国标模式视觉区分） */
.hot-banner {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: #9a6700;
  background: #fff8e6;
  border: 1px solid #f0dfae;
  border-radius: 8px;
  padding: 6px 10px;
  margin-bottom: 8px;
}

.mode-bar {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.mode-switch :deep(.el-radio-button__inner) {
  font-size: 12.5px;
}

.thinking {
  display: flex;
  align-items: center;
  gap: 5px;
}

.thinking-text {
  margin-left: 6px;
  font-size: 13px;
  color: var(--ink-3);
}

.dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--brand);
  animation: bounce 1.2s infinite ease-in-out;
}

.dot:nth-child(2) {
  animation-delay: 0.15s;
}

.dot:nth-child(3) {
  animation-delay: 0.3s;
}

@keyframes bounce {
  0%, 80%, 100% { transform: translateY(0); opacity: 0.4; }
  40% { transform: translateY(-5px); opacity: 1; }
}

/* ---------------- 输入区 ---------------- */
.composer {
  flex-shrink: 0;
  padding: 14px 8% 18px;
  background: linear-gradient(180deg, rgba(247, 246, 244, 0), #f7f6f4 40%);
}

.composer :deep(.el-textarea__inner) {
  border-radius: 12px;
  padding: 12px 14px;
  box-shadow: 0 2px 12px rgba(31, 35, 41, 0.05);
}

.composer-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 10px;
}

.tip {
  font-size: 11.5px;
  color: var(--ink-3);
}

@media (max-width: 820px) {
  .sidebar {
    display: none;
  }

  .hamburger {
    display: inline-flex;
  }

  .topbar {
    height: 58px;
    padding: 0 10px 0 4px;
  }

  .topbar-title {
    font-size: 14px;
    max-width: 46vw;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  /* 副标题在手机上只会挤压标题，隐藏后更清爽 */
  .topbar-sub {
    display: none;
  }

  .topbar-actions .admin-tag {
    display: none;
  }

  /* 窄屏下入口只留图标，给标题让出空间（功能仍在，点击区域 32px 可点） */
  .nav-btn {
    padding: 6px 8px;
    font-size: 0;
    gap: 0;
  }

  .nav-btn .el-icon {
    font-size: 15px;
  }

  .messages {
    padding: 14px 12px;
  }

  .msg-body {
    max-width: 88%;
  }

  .samples {
    grid-template-columns: 1fr;
  }

  .composer {
    padding: 10px 12px 14px;
  }

  .tip {
    display: none;
  }

  .followup-item {
    font-size: 12px;
  }
}
</style>
