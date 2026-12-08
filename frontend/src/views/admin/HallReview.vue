<template>
  <div class="page-card">
    <el-alert class="notice" type="info" :closable="false" show-icon
              title="大厅采用策展制：用户只能公开系统内带引用来源的回答，这里审核通过后才会在前台展示。审核时请重点看引用是否与结论匹配。" />

    <div class="toolbar">
      <el-radio-group v-model="status" size="small" @change="reload">
        <el-radio-button label="PENDING">待审核</el-radio-button>
        <el-radio-button label="PUBLISHED">已公开</el-radio-button>
        <el-radio-button label="REJECTED">未通过</el-radio-button>
        <el-radio-button label="HIDDEN">已下架</el-radio-button>
      </el-radio-group>
      <el-input v-model="keyword" placeholder="搜索问题" clearable style="width: 200px" :prefix-icon="Search"
                @keyup.enter="reload" @clear="reload" />
      <el-button :icon="Refresh" @click="reload">刷新</el-button>
      <div class="spacer"></div>
      <span class="count">共 {{ total }} 条</span>
    </div>

    <div v-loading="loading" class="list">
      <el-empty v-if="!loading && !rows.length" :description="status === 'PENDING' ? '没有待审核内容' : '暂无数据'" />

      <article v-for="post in rows" :key="post.id" class="item">
        <div class="item-head">
          <el-tag size="small" :type="statusType(post.status)">{{ post.statusText }}</el-tag>
          <el-tag v-if="post.featured" size="small" type="warning" effect="plain">精选</el-tag>
          <span class="author">{{ post.authorName }}</span>
          <span class="meta">{{ post.category || '未分类' }} · {{ formatTime(post.createTime) }}</span>
        </div>

        <h3 class="q">{{ post.question }}</h3>
        <p class="a" :class="{ expanded: expanded.has(post.id) }">{{ post.answer }}</p>
        <button type="button" class="more" @click="toggle(post.id)">
          {{ expanded.has(post.id) ? '收起' : '展开全文' }}
        </button>

        <div v-if="post.sources && post.sources.length" class="sources">
          <span class="sources-label">引用 {{ post.sources.length }} 条：</span>
          <span v-for="(s, i) in post.sources" :key="i" class="source-tag">
            {{ s.docTitle }}{{ s.docNo ? `（${s.docNo}）` : '' }}
          </span>
        </div>
        <div v-else class="sources warn">⚠ 该内容没有引用来源，建议驳回</div>

        <div class="item-foot">
          <span class="meta">{{ post.likeCount }} 赞 · {{ post.viewCount }} 浏览 · {{ post.favCount }} 收藏</span>
          <div class="spacer"></div>

          <template v-if="post.status === 'PENDING'">
            <el-select v-model="categoryOf[post.id]" placeholder="分类" size="small" style="width: 110px"
                       clearable>
              <el-option v-for="c in categories" :key="c" :label="c" :value="c" />
            </el-select>
            <el-checkbox v-model="featuredOf[post.id]" size="small">设为精选</el-checkbox>
            <el-button size="small" type="success" plain @click="review(post, true)">通过</el-button>
            <el-button size="small" type="danger" plain @click="review(post, false)">驳回</el-button>
          </template>

          <template v-else-if="post.status === 'PUBLISHED'">
            <el-button size="small" @click="toggleFeatured(post)">
              {{ post.featured ? '取消精选' : '设为精选' }}
            </el-button>
            <el-button size="small" type="warning" plain @click="changeStatus(post, 'HIDDEN')">下架</el-button>
          </template>

          <template v-else>
            <el-button size="small" type="success" plain @click="review(post, true)">恢复公开</el-button>
          </template>
        </div>
      </article>
    </div>

    <el-pagination v-if="total" class="pager" background layout="total, prev, pager, next" :total="total"
                   v-model:current-page="current" :page-size="size" @current-change="load" />
  </div>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh, Search } from '@element-plus/icons-vue'
import { adminHallPosts, changeHallStatus, reviewHallPost } from '@/api'

/**
 * 大厅内容审核。
 *
 * 审核动作只做三件事：通过（可同时设精选）、驳回（需写意见）、下架。
 * 不做内容编辑 —— 大厅的答案必须与问答记录一致，一旦允许管理员改写，
 * "可溯源"这个前提就不成立了；发现问题应当驳回，让用户重新提问。
 */
const status = ref('PENDING')
const keyword = ref('')
const rows = ref([])
const total = ref(0)
const current = ref(1)
const size = 10
const loading = ref(false)
const expanded = reactive(new Set())
const categoryOf = reactive({})
const featuredOf = reactive({})
const categories = ['水电', '防水', '瓦工', '木工', '油漆', '验收', '其他']

onMounted(load)

async function load() {
  loading.value = true
  try {
    const data = await adminHallPosts({ current: current.value, size, status: status.value, keyword: keyword.value })
    rows.value = data.records || []
    total.value = data.total || 0
    rows.value.forEach((p) => {
      if (!(p.id in categoryOf)) categoryOf[p.id] = p.category || ''
      if (!(p.id in featuredOf)) featuredOf[p.id] = !!p.featured
    })
  } finally {
    loading.value = false
  }
}

function reload() {
  current.value = 1
  load()
}

function statusType(s) {
  return { PENDING: 'warning', PUBLISHED: 'success', REJECTED: 'danger', HIDDEN: 'info' }[s] || 'info'
}

function toggle(id) {
  if (expanded.has(id)) expanded.delete(id)
  else expanded.add(id)
}

async function review(post, pass) {
  let remark = ''
  if (!pass) {
    try {
      const { value } = await ElMessageBox.prompt('请填写驳回原因（会记录在审核意见中）', '驳回', {
        confirmButtonText: '驳回',
        cancelButtonText: '取消',
        inputPlaceholder: '例如：引用条文与结论不匹配'
      })
      remark = value
    } catch (e) {
      return
    }
  }
  await reviewHallPost(post.id, {
    pass,
    remark,
    category: categoryOf[post.id] || null,
    featured: !!featuredOf[post.id]
  })
  ElMessage.success(pass ? '已通过并公开' : '已驳回')
  load()
}

async function toggleFeatured(post) {
  await reviewHallPost(post.id, { pass: true, featured: !post.featured, category: post.category })
  ElMessage.success(post.featured ? '已取消精选' : '已设为精选')
  load()
}

async function changeStatus(post, next) {
  await ElMessageBox.confirm(`确定将「${post.question}」${next === 'HIDDEN' ? '下架' : '恢复'}？`, '操作确认', {
    type: 'warning'
  })
  await changeHallStatus(post.id, next)
  ElMessage.success('已更新')
  load()
}

function formatTime(value) {
  if (!value) return ''
  return String(value).replace('T', ' ').slice(0, 16)
}
</script>

<style scoped>
.notice {
  margin-bottom: 14px;
}

.toolbar {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 14px;
  flex-wrap: wrap;
}

.count {
  font-size: 12.5px;
  color: var(--ink-3);
}

.list {
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-height: 160px;
}

.item {
  border: 1px solid var(--line);
  border-radius: 10px;
  padding: 14px 16px;
  background: #fff;
}

.item-head {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  color: var(--ink-3);
  margin-bottom: 8px;
}

.author {
  color: var(--ink-2);
}

.meta {
  color: var(--ink-3);
  font-size: 12px;
}

.q {
  margin: 0 0 8px;
  font-size: 15px;
  color: var(--ink);
  line-height: 1.5;
}

.a {
  margin: 0;
  font-size: 13px;
  line-height: 1.75;
  color: var(--ink-2);
  white-space: pre-wrap;
  display: -webkit-box;
  -webkit-line-clamp: 4;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.a.expanded {
  display: block;
  -webkit-line-clamp: unset;
}

.more {
  border: none;
  background: transparent;
  color: var(--brand);
  font-size: 12px;
  cursor: pointer;
  padding: 4px 0;
}

.sources {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  align-items: center;
  margin-top: 8px;
  font-size: 12px;
  color: var(--ink-3);
}

.sources.warn {
  color: #d9534f;
}

.source-tag {
  font-size: 11.5px;
  color: var(--brand-dark);
  background: #fdf6ef;
  border: 1px solid #f0e0cf;
  border-radius: 5px;
  padding: 1px 7px;
}

.item-foot {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-top: 12px;
  padding-top: 10px;
  border-top: 1px dashed var(--line);
  flex-wrap: wrap;
}

.pager {
  margin-top: 14px;
  justify-content: flex-end;
}

@media (max-width: 900px) {
  .item-foot {
    gap: 8px;
  }
}
</style>
