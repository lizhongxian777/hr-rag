<template>
  <div class="page-card">
    <el-alert class="notice" type="info" :closable="false" show-icon
              title="人工复核闸门：只有在本页点击「审核通过」的采集内容，才会生成知识库文档并进入解析流程；系统不会自动入库。" />

    <div class="toolbar">
      <el-input v-model="query.keyword" placeholder="搜索标题" clearable style="width: 200px"
                :prefix-icon="Search" @keyup.enter="load" @clear="load" />
      <el-select v-model="query.status" placeholder="全部状态" clearable style="width: 150px" @change="load">
        <el-option label="待审核" value="PENDING" />
        <el-option label="审核通过" value="APPROVED" />
        <el-option label="已驳回" value="REJECTED" />
        <el-option label="已生成文档" value="IMPORTED" />
      </el-select>
      <el-button :icon="Refresh" @click="load">刷新</el-button>
      <div class="spacer"></div>
      <span class="count">待审核 {{ pending }} 条</span>
    </div>

    <el-table :data="rows" v-loading="loading" border stripe>
      <el-table-column prop="id" label="ID" width="70" />
      <el-table-column label="标题 / 来源" min-width="300">
        <template #default="{ row }">
          <div class="title">{{ row.title || '(无标题)' }}</div>
          <a class="url" :href="row.sourceUrl" target="_blank" rel="noreferrer">{{ row.sourceUrl }}</a>
        </template>
      </el-table-column>
      <el-table-column prop="fileType" label="类型" width="80" />
      <el-table-column label="AI 评估" width="130">
        <template #default="{ row }">
          <el-tooltip v-if="row.aiScore != null" :content="row.aiComment || ''" placement="top">
            <el-tag size="small" :type="row.aiScore >= 8 ? 'success' : row.aiScore >= 6 ? 'warning' : 'info'">
              相关度 {{ row.aiScore }}/10
            </el-tag>
          </el-tooltip>
          <span v-else class="muted">—</span>
        </template>
      </el-table-column>
      <el-table-column prop="contentLength" label="正文字数" width="100" />
      <el-table-column label="状态" width="120">
        <template #default="{ row }">
          <el-tag size="small" :type="statusType(row.status)">{{ row.statusText }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="createTime" label="采集时间" width="170" />
      <el-table-column label="操作" width="200" fixed="right">
        <template #default="{ row }">
          <el-button size="small" link type="primary" @click="preview(row)">查看正文</el-button>
          <el-button v-if="row.status === 'PENDING'" size="small" link type="success" @click="openReview(row)">
            审核
          </el-button>
          <el-tag v-if="row.docId" size="small" effect="plain">文档 #{{ row.docId }}</el-tag>
        </template>
      </el-table-column>
    </el-table>

    <el-pagination class="pager" background layout="total, prev, pager, next" :total="total"
                   v-model:current-page="query.current" v-model:page-size="query.size" @change="load" />

    <!-- 正文预览 -->
    <el-drawer v-model="previewVisible" size="55%" :title="current?.title || '采集正文'">
      <div class="meta">
        <span>来源：<a :href="current?.sourceUrl" target="_blank" rel="noreferrer">{{ current?.sourceUrl }}</a></span>
        <span>字数：{{ current?.contentLength }}</span>
        <span>采集时间：{{ current?.createTime }}</span>
        <span v-if="current?.aiScore != null">AI 评估：{{ current.aiScore }}/10 —— {{ current.aiComment }}</span>
      </div>
      <pre class="content">{{ current?.contentText }}</pre>
    </el-drawer>

    <!-- 审核 -->
    <el-dialog v-model="reviewVisible" title="采集内容人工审核" width="560px">
      <el-alert type="warning" :closable="false" show-icon
                title="请确认：内容为公开的家装规范/标准条文，来源合法，且不包含版权受限的整本付费标准。" />
      <el-form :model="form" label-width="90px" class="mt">
        <el-form-item label="审核结论">
          <el-radio-group v-model="form.pass">
            <el-radio :value="true">通过并生成文档</el-radio>
            <el-radio :value="false">驳回</el-radio>
          </el-radio-group>
        </el-form-item>
        <template v-if="form.pass">
          <el-form-item label="文档标题">
            <el-input v-model="form.title" />
          </el-form-item>
          <el-form-item label="标准号">
            <el-input v-model="form.docNo" placeholder="如：GB 50327-2001" />
          </el-form-item>
          <el-form-item label="分类">
            <el-select v-model="form.category" style="width: 100%">
              <el-option v-for="c in categories" :key="c" :label="c" :value="c" />
            </el-select>
          </el-form-item>
        </template>
        <el-form-item label="审核意见">
          <el-input v-model="form.remark" type="textarea" :rows="3"
                    :placeholder="form.pass ? '可填写来源与合规说明' : '请说明驳回原因'" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="reviewVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submit">提交审核</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Refresh, Search } from '@element-plus/icons-vue'
import { pageResources, pendingCount, reviewResource } from '@/api'

const route = useRoute()
const categories = ['综合', '水电', '泥瓦', '木工', '油漆', '防水', '验收', '材料', '安全']

const rows = ref([])
const total = ref(0)
const pending = ref(0)
const loading = ref(false)
const query = reactive({
  current: 1,
  size: 10,
  keyword: '',
  status: 'PENDING',
  taskId: route.query.taskId ? Number(route.query.taskId) : undefined
})

const previewVisible = ref(false)
const reviewVisible = ref(false)
const submitting = ref(false)
const current = ref(null)
const form = reactive({ pass: true, remark: '', title: '', docNo: '', category: '综合' })

onMounted(async () => {
  if (route.query.status) query.status = route.query.status
  await load()
})

async function load() {
  loading.value = true
  try {
    const data = await pageResources(query)
    rows.value = data.records || []
    total.value = data.total || 0
    pending.value = await pendingCount()
  } finally {
    loading.value = false
  }
}

function statusType(status) {
  return { PENDING: 'warning', APPROVED: 'success', REJECTED: 'danger', IMPORTED: 'success' }[status] || 'info'
}

function preview(row) {
  current.value = row
  previewVisible.value = true
}

function openReview(row) {
  current.value = row
  form.pass = true
  form.remark = ''
  form.title = row.title
  form.docNo = ''
  form.category = '综合'
  reviewVisible.value = true
}

async function submit() {
  if (!form.pass && !form.remark.trim()) {
    ElMessage.warning('驳回时请填写原因')
    return
  }
  submitting.value = true
  try {
    const docId = await reviewResource(current.value.id, { ...form })
    ElMessage.success(form.pass ? `审核通过，已生成文档 #${docId}，正在后台解析` : '已驳回')
    reviewVisible.value = false
    await load()
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped>
.notice {
  margin-bottom: 14px;
}

.title {
  font-weight: 600;
  font-size: 13.5px;
}

.url {
  font-size: 11.5px;
  color: var(--ink-3);
  word-break: break-all;
}

.count {
  font-size: 12.5px;
  color: var(--brand);
  font-weight: 600;
}

.pager {
  margin-top: 14px;
  justify-content: flex-end;
}

.meta {
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: 12.5px;
  color: var(--ink-2);
  padding-bottom: 12px;
  border-bottom: 1px dashed var(--line);
}

.content {
  margin-top: 12px;
  white-space: pre-wrap;
  font-family: inherit;
  font-size: 13.5px;
  line-height: 1.9;
  color: var(--ink);
}

.mt {
  margin-top: 14px;
}
</style>
