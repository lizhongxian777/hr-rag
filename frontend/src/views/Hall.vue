<template>
  <div class="hall-page">
    <header class="topbar">
      <div class="brand" @click="router.push('/')">
        <div class="brand-logo">家</div>
        <div>
          <div class="brand-name">问答大厅</div>
          <div class="brand-sub">来自真实问答的策展广场</div>
        </div>
      </div>
      <nav class="nav">
        <button type="button" class="nav-item" @click="router.push('/')">智能问答</button>
        <button type="button" class="nav-item active">问答大厅</button>
        <button type="button" class="nav-item" @click="router.push('/favorites')">我的收藏</button>
      </nav>
      <UserMenu />
    </header>

    <main class="body">
      <!-- 顶部说明：为什么这里没有自由发帖 -->
      <section class="intro">
        <div class="intro-main">
          <h1>大家都在问的装修规范问题</h1>
          <p>
            大厅里的每一条问答都由系统作答并附带规范原文引用，经管理员审核后才公开。
            这里不开放自由发帖 —— 你看到的每个结论都能点开原文核对。
          </p>
        </div>
        <div class="intro-stats">
          <div class="stat">
            <span class="stat-num">{{ totals.published || 0 }}</span>
            <span class="stat-label">条已公开</span>
          </div>
          <div class="stat">
            <span class="stat-num">{{ totals.featured || 0 }}</span>
            <span class="stat-label">条精选</span>
          </div>
        </div>
      </section>

      <div class="layout">
        <!-- 左：问答列表 -->
        <section class="list-panel">
          <div class="toolbar">
            <div class="sort-group">
              <button type="button" :class="['chip', sort === 'hot' && 'on']" @click="switchSort('hot')">最热</button>
              <button type="button" :class="['chip', sort === 'new' && 'on']" @click="switchSort('new')">最新</button>
              <button type="button" :class="['chip', tab === 'mine' && 'on']" @click="switchTab('mine')">我的公开</button>
            </div>
            <el-input v-model="keyword" class="search" placeholder="搜索问题或标签" clearable :prefix-icon="Search"
                      @keyup.enter="reload" @clear="reload" />
          </div>

          <div class="cats">
            <button v-for="c in categories" :key="c" type="button"
                    :class="['cat', category === c && 'on']" @click="pickCategory(c)">{{ c }}</button>
          </div>

          <div v-loading="loading" class="cards">
            <el-empty v-if="!loading && !list.length"
                      :description="tab === 'mine' ? '你还没有公开过问答，去问答页把好答案公开出来吧' : '暂时没有内容，换个分类看看'" />

            <article v-for="post in list" :key="post.id" class="card">
              <div class="card-head">
                <span v-if="post.featured" class="badge featured">精选</span>
                <span v-if="post.category" class="badge">{{ post.category }}</span>
                <span v-if="tab === 'mine'" class="badge" :class="statusClass(post.status)">
                  {{ post.statusText }}
                </span>
                <span class="author">{{ post.authorName }}</span>
                <span class="time">{{ formatTime(post.createTime) }}</span>
              </div>

              <h2 class="q" @click="openDetail(post)">{{ post.question }}</h2>
              <p class="a" @click="openDetail(post)">{{ excerpt(post.answer) }}</p>

              <div v-if="post.sources && post.sources.length" class="sources">
                <span class="sources-label">引用 {{ post.sources.length }} 条</span>
                <span v-for="(s, i) in post.sources.slice(0, 2)" :key="i" class="source-tag">
                  {{ s.docTitle }}{{ s.docNo ? `（${s.docNo}）` : '' }}
                </span>
              </div>

              <div class="card-foot">
                <button type="button" :class="['act', post.liked && 'on']" @click="like(post)">
                  <el-icon><Star /></el-icon>{{ post.likeCount || 0 }}
                </button>
                <button type="button" :class="['act', post.faved && 'on']" @click="fav(post)">
                  <el-icon><Collection /></el-icon>{{ post.faved ? '已收藏' : '收藏' }}
                </button>
                <span class="act static"><el-icon><View /></el-icon>{{ post.viewCount || 0 }}</span>
                <div class="spacer"></div>
                <el-button size="small" type="primary" plain :icon="ChatDotRound" @click="askSame(post)">
                  一键同问
                </el-button>
                <button v-if="tab !== 'mine'" type="button" class="link" @click="report(post)">举报</button>
              </div>
            </article>

            <div v-if="list.length" class="pager">
              <el-pagination background layout="prev, pager, next" :total="total" :page-size="size"
                             :current-page="current" @current-change="onPage" />
            </div>
          </div>
        </section>

        <!-- 右：规范热度榜 -->
        <aside class="side-panel">
          <div class="side-card">
            <h3>规范热度榜</h3>
            <p class="side-tip">按被问答引用次数自动统计，无需人工维护</p>
            <ol class="rank">
              <li v-for="(doc, i) in hotDocs" :key="doc.docId || i">
                <span class="rank-no" :class="{ top: i < 3 }">{{ i + 1 }}</span>
                <div class="rank-main">
                  <div class="rank-title">{{ doc.docTitle }}</div>
                  <div class="rank-sub">{{ doc.docNo || '未标注标准号' }} · 被引用 {{ doc.citations }} 次</div>
                </div>
              </li>
            </ol>
            <el-empty v-if="!hotDocs.length" description="还没有引用数据" :image-size="60" />
          </div>

          <div class="side-card tips">
            <h3>如何让好答案进大厅</h3>
            <ol>
              <li>在问答页提问，得到带引用来源的回答</li>
              <li>点击回答下方的「公开到大厅」</li>
              <li>管理员审核通过后展示在这里</li>
            </ol>
          </div>
        </aside>
      </div>
    </main>

    <!-- 详情 -->
    <el-dialog v-model="detailVisible" :title="detail?.question" width="min(760px, 92vw)" class="detail-dialog">
      <div v-if="detail" class="detail">
        <div class="detail-meta">
          <span class="author">{{ detail.authorName }}</span>
          <span class="time">{{ formatTime(detail.createTime) }}</span>
          <span v-if="detail.category" class="badge">{{ detail.category }}</span>
        </div>
        <div class="detail-answer">{{ detail.answer }}</div>

        <div v-if="detail.sources && detail.sources.length" class="detail-sources">
          <h4>引用依据</h4>
          <div v-for="(s, i) in detail.sources" :key="i" class="detail-source">
            <div class="ds-head">
              <span class="ds-no">[{{ s.rankNo || i + 1 }}]</span>
              <span class="ds-title">{{ s.docTitle }}</span>
              <span v-if="s.docNo" class="ds-docno">{{ s.docNo }}</span>
            </div>
            <p class="ds-snippet">{{ s.snippet }}</p>
          </div>
        </div>
      </div>
      <template #footer>
        <el-button @click="detailVisible = false">关闭</el-button>
        <el-button type="primary" :icon="ChatDotRound" @click="askSame(detail)">带着这个问题去问</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ChatDotRound, Collection, Search, Star, View } from '@element-plus/icons-vue'
import {
  addFavorite,
  hallDetail,
  hallHotDocs,
  hallStats,
  likeHallPost,
  myHallPosts,
  pageHall,
  removeFavoriteByTarget,
  reportHallPost
} from '@/api'
import UserMenu from '@/components/UserMenu.vue'
import { useUserStore } from '@/stores/user'

/**
 * 问答大厅：策展广场。
 *
 * 交互上刻意只有四件事：看、赞、收藏、一键同问。
 * 不提供评论，是因为"业主之间的经验交流"恰恰是本系统要避免的不可靠信息源；
 * 真正需要讨论时，用户会带着问题回到问答页获得带引用的回答。
 */
const router = useRouter()
const store = useUserStore()

const list = ref([])
const total = ref(0)
const current = ref(1)
const size = 10
const sort = ref('hot')
const category = ref('')
const keyword = ref('')
const tab = ref('all')
const loading = ref(false)
const hotDocs = ref([])
const totals = ref({})
const detail = ref(null)
const detailVisible = ref(false)

const categories = ['', '水电', '防水', '瓦工', '木工', '油漆', '验收']

const statusClass = (status) => ({
  'status-pending': status === 'PENDING',
  'status-rejected': status === 'REJECTED',
  'status-hidden': status === 'HIDDEN'
})

async function loadList() {
  loading.value = true
  try {
    const params = { current: current.value, size, sort: sort.value }
    if (category.value) params.category = category.value
    if (keyword.value) params.keyword = keyword.value
    const res = tab.value === 'mine'
      ? await myHallPosts({ current: current.value, size })
      : await pageHall(params)
    list.value = res.records || []
    total.value = res.total || 0
  } finally {
    loading.value = false
  }
}

async function loadHot() {
  try {
    hotDocs.value = await hallHotDocs(8)
  } catch (e) {
    hotDocs.value = []
  }
}

async function loadStats() {
  // 概览数字来自后台接口，业主没有权限；非管理员直接用当前列表长度兜底，
  // 避免为了两个装饰性数字触发 403 提示。
  if (!store.isAdmin) {
    totals.value = {}
    return
  }
  try {
    const data = await hallStats()
    totals.value = { published: data.published, featured: data.featured || 0 }
  } catch (e) {
    totals.value = {}
  }
}

function reload() {
  current.value = 1
  loadList()
}

function switchSort(value) {
  sort.value = value
  tab.value = 'all'
  reload()
}

function switchTab(value) {
  tab.value = value
  reload()
}

function pickCategory(c) {
  category.value = c
  reload()
}

function onPage(page) {
  current.value = page
  loadList()
}

async function like(post) {
  if (tab.value === 'mine' && post.status !== 'PUBLISHED') {
    ElMessage.info('审核通过后才能被点赞')
    return
  }
  try {
    const data = await likeHallPost(post.id)
    post.liked = data.liked
    post.likeCount = data.likeCount
  } catch (e) {
    ElMessage.warning(e.message || '操作失败')
  }
}

async function fav(post) {
  try {
    if (post.faved) {
      await removeFavoriteByTarget('HALL', post.id)
      post.faved = false
    } else {
      await addFavorite({ targetType: 'HALL', targetId: post.id })
      post.faved = true
      ElMessage.success('已收藏，可在「我的收藏」查看')
    }
  } catch (e) {
    ElMessage.warning(e.message || '操作失败')
  }
}

async function openDetail(post) {
  if (!post || !post.id) return
  try {
    detail.value = await hallDetail(post.id)
    detailVisible.value = true
    post.viewCount = detail.value.viewCount
  } catch (e) {
    ElMessage.warning(e.message || '内容不可用')
  }
}

function askSame(post) {
  if (!post) return
  detailVisible.value = false
  router.push({ path: '/', query: { q: post.question } })
}

async function report(post) {
  try {
    const { value } = await ElMessageBox.prompt('请简要说明举报原因', '举报内容', {
      confirmButtonText: '提交',
      cancelButtonText: '取消',
      inputPlaceholder: '例如：内容与规范不符 / 涉及广告'
    })
    if (!value || !value.trim()) return
    await reportHallPost(post.id, { reason: value.trim() })
    ElMessage.success('已提交，管理员会尽快处理')
  } catch (e) {
    if (e !== 'cancel') ElMessage.warning(e.message || '提交失败')
  }
}

function excerpt(text) {
  if (!text) return ''
  const flat = text.replace(/\s+/g, ' ').trim()
  return flat.length > 160 ? flat.slice(0, 160) + '…' : flat
}

function formatTime(value) {
  if (!value) return ''
  return String(value).replace('T', ' ').slice(0, 16)
}

onMounted(async () => {
  await Promise.all([loadList(), loadHot(), loadStats()])
})
</script>

<style scoped>
.hall-page {
  min-height: 100vh;
  background: var(--bg);
}

.topbar {
  display: flex;
  align-items: center;
  gap: 16px;
  padding: 12px 24px;
  background: #fff;
  border-bottom: 1px solid var(--line);
  position: sticky;
  top: 0;
  z-index: 10;
}

.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  cursor: pointer;
}

.brand-logo {
  width: 34px;
  height: 34px;
  border-radius: 9px;
  background: var(--brand);
  color: #fff;
  display: flex;
  align-items: center;
  justify-content: center;
  font-weight: 700;
}

.brand-name {
  font-size: 15px;
  font-weight: 700;
  color: var(--ink);
}

.brand-sub {
  font-size: 11.5px;
  color: var(--ink-3);
}

.nav {
  display: flex;
  gap: 4px;
  margin-left: 20px;
  flex: 1;
}

.nav-item {
  border: none;
  background: transparent;
  padding: 7px 12px;
  border-radius: 8px;
  font-size: 13.5px;
  color: var(--ink-2);
  cursor: pointer;
}

.nav-item:hover {
  background: var(--brand-light);
  color: var(--brand-dark);
}

.nav-item.active {
  background: var(--brand-light);
  color: var(--brand-dark);
  font-weight: 600;
}

.body {
  max-width: 1180px;
  margin: 0 auto;
  padding: 24px 24px 48px;
}

.intro {
  display: flex;
  gap: 24px;
  align-items: center;
  justify-content: space-between;
  background: linear-gradient(120deg, #fff 0%, #fdf7f1 100%);
  border: 1px solid var(--line);
  border-radius: var(--radius);
  padding: 22px 26px;
  box-shadow: var(--shadow);
}

.intro-main h1 {
  margin: 0 0 8px;
  font-size: 21px;
  color: var(--ink);
}

.intro-main p {
  margin: 0;
  color: var(--ink-2);
  font-size: 13.5px;
  line-height: 1.7;
  max-width: 620px;
}

.intro-stats {
  display: flex;
  gap: 28px;
}

.stat {
  display: flex;
  flex-direction: column;
  align-items: center;
}

.stat-num {
  font-size: 24px;
  font-weight: 700;
  color: var(--brand);
}

.stat-label {
  font-size: 12px;
  color: var(--ink-3);
}

.layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 300px;
  gap: 20px;
  margin-top: 20px;
}

.toolbar {
  display: flex;
  gap: 12px;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12px;
}

.sort-group {
  display: flex;
  gap: 6px;
}

.chip {
  border: 1px solid var(--line);
  background: #fff;
  border-radius: 16px;
  padding: 6px 14px;
  font-size: 13px;
  color: var(--ink-2);
  cursor: pointer;
}

.chip.on {
  background: var(--brand);
  border-color: var(--brand);
  color: #fff;
}

.search {
  max-width: 260px;
}

.cats {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 14px;
}

.cat {
  border: none;
  background: #fff;
  border-radius: 8px;
  padding: 5px 12px;
  font-size: 12.5px;
  color: var(--ink-2);
  cursor: pointer;
}

.cat.on {
  background: var(--brand-light);
  color: var(--brand-dark);
  font-weight: 600;
}

.cards {
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-height: 200px;
}

.card {
  background: #fff;
  border: 1px solid var(--line);
  border-radius: var(--radius);
  padding: 18px 20px;
  transition: box-shadow 0.15s, border-color 0.15s;
}

.card:hover {
  border-color: #e2cdb6;
  box-shadow: var(--shadow);
}

.card-head {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  color: var(--ink-3);
  margin-bottom: 8px;
}

.badge {
  background: var(--brand-light);
  color: var(--brand-dark);
  border-radius: 6px;
  padding: 1px 7px;
  font-size: 11.5px;
}

.badge.featured {
  background: #fff3e0;
  color: #ad6800;
  font-weight: 600;
}

.status-pending {
  background: #eef3ff;
  color: #2f54eb;
}

.status-rejected {
  background: #fdf2f2;
  color: #d9534f;
}

.status-hidden {
  background: #f2f3f5;
  color: var(--ink-3);
}

.author {
  color: var(--ink-2);
}

.time {
  margin-left: auto;
}

.q {
  margin: 0 0 8px;
  font-size: 16px;
  line-height: 1.5;
  color: var(--ink);
  cursor: pointer;
}

.q:hover {
  color: var(--brand-dark);
}

.a {
  margin: 0;
  font-size: 13.5px;
  line-height: 1.75;
  color: var(--ink-2);
  cursor: pointer;
  white-space: pre-wrap;
}

.sources {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  align-items: center;
  margin-top: 10px;
}

.sources-label {
  font-size: 12px;
  color: var(--ink-3);
}

.source-tag {
  font-size: 11.5px;
  color: var(--brand-dark);
  background: #fdf6ef;
  border: 1px solid #f0e0cf;
  border-radius: 5px;
  padding: 1px 7px;
}

.card-foot {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px dashed var(--line);
}

.act {
  border: none;
  background: transparent;
  color: var(--ink-3);
  font-size: 12.5px;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  cursor: pointer;
  padding: 4px 6px;
  border-radius: 6px;
}

.act:hover {
  background: var(--brand-light);
  color: var(--brand-dark);
}

.act.on {
  color: var(--brand);
  font-weight: 600;
}

.act.static {
  cursor: default;
}

.act.static:hover {
  background: transparent;
  color: var(--ink-3);
}

.spacer {
  flex: 1;
}

.link {
  border: none;
  background: transparent;
  color: var(--ink-3);
  font-size: 12px;
  cursor: pointer;
  text-decoration: underline;
}

.pager {
  display: flex;
  justify-content: center;
  padding: 8px 0 0;
}

.side-panel {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.side-card {
  background: #fff;
  border: 1px solid var(--line);
  border-radius: var(--radius);
  padding: 16px 18px;
}

.side-card h3 {
  margin: 0 0 6px;
  font-size: 14.5px;
  color: var(--ink);
}

.side-tip {
  margin: 0 0 12px;
  font-size: 11.5px;
  color: var(--ink-3);
}

.rank {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.rank li {
  display: flex;
  gap: 10px;
  align-items: flex-start;
}

.rank-no {
  width: 20px;
  height: 20px;
  border-radius: 6px;
  background: #f2f3f5;
  color: var(--ink-3);
  font-size: 11.5px;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.rank-no.top {
  background: var(--brand);
  color: #fff;
  font-weight: 700;
}

.rank-title {
  font-size: 13px;
  color: var(--ink);
  line-height: 1.4;
}

.rank-sub {
  font-size: 11.5px;
  color: var(--ink-3);
  margin-top: 2px;
}

.tips ol {
  margin: 0;
  padding-left: 18px;
  color: var(--ink-2);
  font-size: 12.5px;
  line-height: 1.9;
}

.detail-answer {
  white-space: pre-wrap;
  font-size: 14px;
  line-height: 1.8;
  color: var(--ink);
  margin: 12px 0 16px;
}

.detail-meta {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 12px;
  color: var(--ink-3);
}

.detail-sources h4 {
  margin: 0 0 8px;
  font-size: 13px;
  color: var(--ink-2);
}

.detail-source {
  background: #faf9f7;
  border: 1px solid var(--line);
  border-radius: 8px;
  padding: 10px 12px;
  margin-bottom: 8px;
}

.ds-head {
  display: flex;
  gap: 8px;
  align-items: baseline;
  font-size: 12.5px;
}

.ds-no {
  color: var(--brand);
  font-weight: 700;
}

.ds-title {
  color: var(--ink);
  font-weight: 600;
}

.ds-docno {
  color: var(--ink-3);
}

.ds-snippet {
  margin: 6px 0 0;
  font-size: 12.5px;
  line-height: 1.7;
  color: var(--ink-2);
}

@media (max-width: 900px) {
  .layout {
    grid-template-columns: 1fr;
  }

  .side-panel {
    order: -1;
  }

  .intro {
    flex-direction: column;
    align-items: flex-start;
    gap: 14px;
  }

  .nav {
    display: none;
  }

  .toolbar {
    flex-direction: column;
    align-items: stretch;
    gap: 8px;
  }

  .search {
    max-width: none;
  }

  .topbar {
    padding: 10px 14px;
  }

  .body {
    padding: 16px 14px 40px;
  }

  .q {
    font-size: 15px;
  }
}
</style>
