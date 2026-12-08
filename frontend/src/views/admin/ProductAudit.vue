<template>
  <div class="page-card">
    <div class="toolbar">
      <el-select v-model="auditStatus" placeholder="审核状态" style="width: 160px" @change="load">
        <el-option label="待审核" value="PENDING" />
        <el-option label="已通过" value="APPROVED" />
        <el-option label="已驳回" value="REJECTED" />
      </el-select>
      <el-button :icon="Refresh" @click="load">刷新</el-button>
      <div class="spacer"></div>
      <span class="tip">共 {{ rows.length }} 条商品</span>
    </div>

    <el-table :data="rows" v-loading="loading" border stripe>
      <el-table-column prop="merchantName" label="所属商家" width="160" />
      <el-table-column label="标题" min-width="190">
        <template #default="{ row }">
          <div class="cell-title">{{ row.title }}</div>
          <div v-if="row.auditReason" class="cell-reason">驳回：{{ row.auditReason }}</div>
        </template>
      </el-table-column>
      <el-table-column prop="category" label="品类" width="110" />
      <el-table-column label="价格" width="140">
        <template #default="{ row }">{{ priceText(row) }}</template>
      </el-table-column>
      <el-table-column label="详情链接" min-width="140">
        <template #default="{ row }">
          <el-link v-if="row.detailUrl" :href="row.detailUrl" target="_blank" type="primary" underline="never">
            查看详情
          </el-link>
          <span v-else>-</span>
        </template>
      </el-table-column>
      <el-table-column label="描述" min-width="220">
        <template #default="{ row }">
          <div class="desc">{{ row.description || '-' }}</div>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="100">
        <template #default="{ row }">
          <el-tag size="small" :type="auditType(row.auditStatus)">{{ auditLabel(row.auditStatus) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="160" fixed="right">
        <template #default="{ row }">
          <el-button size="small" link type="success" @click="openAudit(row, true)">通过</el-button>
          <el-button size="small" link type="danger" @click="openAudit(row, false)">驳回</el-button>
        </template>
      </el-table-column>
    </el-table>

    <!-- 商品审核弹窗 -->
    <el-dialog v-model="auditVisible" :title="auditForm.pass ? '通过商品审核' : '驳回商品'" width="480px"
               @closed="resetAudit">
      <p class="dialog-tip">《{{ current?.title }}》 · {{ current?.merchantName }}</p>
      <el-input v-model="auditForm.reason" type="textarea" :rows="3"
                :placeholder="auditForm.pass ? '审核意见（可选）' : '驳回原因（必填）'" />
      <template #footer>
        <el-button @click="auditVisible = false">取消</el-button>
        <el-button :type="auditForm.pass ? 'primary' : 'danger'" :loading="auditing" @click="submitAudit">
          确认{{ auditForm.pass ? '通过' : '驳回' }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'
import { adminProducts, auditProduct } from '@/api'

const AUDIT_MAP = {
  PENDING: { label: '待审核', type: 'warning' },
  APPROVED: { label: '已通过', type: 'success' },
  REJECTED: { label: '已驳回', type: 'danger' }
}

const rows = ref([])
const loading = ref(false)
const auditStatus = ref('PENDING')

const auditVisible = ref(false)
const auditing = ref(false)
const current = ref(null)
const auditForm = reactive({ pass: true, reason: '' })

function auditLabel(s) {
  return AUDIT_MAP[s]?.label || s || '-'
}

function auditType(s) {
  return AUDIT_MAP[s]?.type || 'info'
}

function priceText(row) {
  return `${row.priceMin ?? '-'} ~ ${row.priceMax ?? '-'}`
}

onMounted(load)

async function load() {
  loading.value = true
  try {
    const list = await adminProducts(auditStatus.value)
    rows.value = Array.isArray(list) ? list : []
  } finally {
    loading.value = false
  }
}

function resetAudit() {
  auditForm.pass = true
  auditForm.reason = ''
  current.value = null
}

function openAudit(row, pass) {
  resetAudit()
  current.value = row
  auditForm.pass = pass
  auditVisible.value = true
}

async function submitAudit() {
  if (!auditForm.pass && !auditForm.reason.trim()) {
    ElMessage.warning('驳回时请填写驳回原因')
    return
  }
  auditing.value = true
  try {
    await auditProduct(current.value.id, { pass: auditForm.pass, reason: auditForm.reason.trim() })
    ElMessage.success(auditForm.pass ? '审核通过' : '已驳回')
    auditVisible.value = false
    load()
  } catch (e) {
    ElMessage.error(e.message || '审核失败')
  } finally {
    auditing.value = false
  }
}
</script>

<style scoped>
.toolbar .spacer {
  flex: 1;
}

.tip {
  font-size: 12px;
  color: var(--ink-3);
}

.cell-title {
  font-weight: 600;
  font-size: 13.5px;
}

.cell-reason {
  font-size: 12px;
  color: #e03131;
  margin-top: 4px;
}

.desc {
  font-size: 12.5px;
  color: var(--ink-2);
  line-height: 1.5;
  max-height: 60px;
  overflow: hidden;
}

.dialog-tip {
  margin: 0 0 12px;
  font-weight: 600;
}
</style>
