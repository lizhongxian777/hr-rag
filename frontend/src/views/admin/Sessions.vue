<template>
  <div class="page-card">
    <div class="toolbar">
      <el-input v-model="query.keyword" placeholder="搜索会话标题" clearable style="width: 220px"
                :prefix-icon="Search" @keyup.enter="load" @clear="load" />
      <el-input v-model="query.userId" placeholder="按用户ID筛选" clearable style="width: 150px"
                @keyup.enter="load" @clear="load" />
      <el-button :icon="Refresh" @click="load">刷新</el-button>
      <div class="spacer"></div>
      <span class="tip">用于分析业主高频问题，指导知识库补充方向</span>
    </div>

    <el-table :data="rows" v-loading="loading" border stripe>
      <el-table-column prop="id" label="会话ID" width="90" />
      <el-table-column prop="username" label="用户" width="120" />
      <el-table-column prop="title" label="会话标题" min-width="240" show-overflow-tooltip />
      <el-table-column prop="messageCount" label="消息数" width="90" />
      <el-table-column prop="lastTime" label="最后活跃" width="170" />
      <el-table-column prop="createTime" label="创建时间" width="170" />
      <el-table-column label="操作" width="110" fixed="right">
        <template #default="{ row }">
          <el-button size="small" link type="primary" @click="openDetail(row)">查看对话</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-pagination class="pager" background layout="total, prev, pager, next" :total="total"
                   v-model:current-page="query.current" v-model:page-size="query.size" @change="load" />

    <el-drawer v-model="detailVisible" size="58%" :title="`会话详情 · ${current?.title || ''}`">
      <el-empty v-if="!messages.length" description="该会话暂无消息" />
      <div v-for="m in messages" :key="m.id" class="msg" :class="m.role">
        <div class="msg-role">{{ m.role === 'user' ? '业主' : '助手' }}</div>
        <div class="msg-content">
          <div class="text">{{ m.content }}</div>
          <div v-if="m.sources && m.sources.length" class="sources">
            <div class="sources-title">引用溯源</div>
            <div v-for="s in m.sources" :key="s.rankNo" class="source">
              <span class="rank">[{{ s.rankNo }}]</span>
              <b>{{ s.docTitle }}</b>
              <span v-if="s.docNo" class="doc-no">{{ s.docNo }}</span>
              <div class="snippet">{{ s.snippet }}</div>
            </div>
          </div>
          <div class="meta">{{ m.createTime }} · {{ m.latencyMs ? (m.latencyMs / 1000).toFixed(1) + 's' : '' }}</div>
        </div>
      </div>
    </el-drawer>
  </div>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { Refresh, Search } from '@element-plus/icons-vue'
import { adminSessionMessages, adminSessions } from '@/api'

const rows = ref([])
const total = ref(0)
const loading = ref(false)
const query = reactive({ current: 1, size: 10, keyword: '', userId: undefined })

const detailVisible = ref(false)
const current = ref(null)
const messages = ref([])

onMounted(load)

async function load() {
  loading.value = true
  try {
    const data = await adminSessions(query)
    rows.value = data.records || []
    total.value = data.total || 0
  } finally {
    loading.value = false
  }
}

async function openDetail(row) {
  current.value = row
  messages.value = await adminSessionMessages(row.id)
  detailVisible.value = true
}
</script>

<style scoped>
.tip {
  font-size: 12px;
  color: var(--ink-3);
}

.pager {
  margin-top: 14px;
  justify-content: flex-end;
}

.msg {
  display: flex;
  gap: 10px;
  padding: 12px 0;
  border-bottom: 1px dashed var(--line);
}

.msg-role {
  width: 40px;
  flex-shrink: 0;
  font-size: 12px;
  font-weight: 600;
  color: var(--brand);
}

.msg.assistant .msg-role {
  color: #2f9e44;
}

.msg-content {
  flex: 1;
  min-width: 0;
}

.text {
  white-space: pre-wrap;
  font-size: 13.5px;
  line-height: 1.8;
}

.sources {
  margin-top: 8px;
  background: #fcfbf9;
  border: 1px solid var(--line);
  border-radius: 8px;
  padding: 10px;
}

.sources-title {
  font-size: 12px;
  font-weight: 600;
  color: var(--brand-dark);
  margin-bottom: 6px;
}

.source {
  font-size: 12.5px;
  padding: 6px 0;
  border-top: 1px dashed var(--line);
}

.rank {
  color: var(--brand);
  font-weight: 700;
}

.doc-no {
  margin-left: 6px;
  background: var(--brand-light);
  padding: 0 5px;
  border-radius: 4px;
  font-size: 11.5px;
}

.snippet {
  color: var(--ink-2);
  margin-top: 4px;
  line-height: 1.7;
}

.meta {
  font-size: 11.5px;
  color: var(--ink-3);
  margin-top: 6px;
}
</style>
