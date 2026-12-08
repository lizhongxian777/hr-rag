<template>
  <div class="page-card">
    <div class="toolbar">
      <el-input v-model="keyword" placeholder="搜索标题 / 品类" clearable style="width: 220px"
                :prefix-icon="Search" @keyup.enter="load" @clear="load" />
      <el-button type="primary" :icon="Plus" @click="openCreate">新增商品</el-button>
      <el-button :icon="Refresh" @click="load">刷新</el-button>
      <div class="spacer"></div>
      <span class="tip">文案不得含「符合国标」「国标认证」「国家标准」等合规宣称</span>
    </div>

    <el-alert type="info" :closable="false" show-icon class="mb" title="V2.9：这里录入 / 修改的商品与业主端「入驻商家商品区」实时同源，刷新业主端即可看到最新名称、介绍、基础信息与跳转方式。" />

    <el-table :data="filteredRows" v-loading="loading" border stripe>
      <el-table-column label="标题" min-width="190">
        <template #default="{ row }">
          <div class="cell-title">{{ row.title }}</div>
          <div v-if="row.auditReason" class="cell-reason">驳回：{{ row.auditReason }}</div>
        </template>
      </el-table-column>
      <el-table-column prop="category" label="品类" width="110" />
      <el-table-column prop="spec" label="规格" width="120" />
      <el-table-column label="价格区间" width="150">
        <template #default="{ row }">{{ priceText(row) }}</template>
      </el-table-column>
      <el-table-column label="业主端跳转方式" width="180">
        <template #default="{ row }">
          <el-tag size="small" :type="row.detailUrl ? 'warning' : 'success'" effect="plain">
            {{ row.detailUrl ? '外跳商家指定 URL' : '站内商品详情' }}
          </el-tag>
          <div v-if="row.detailUrl" class="cell-link" :title="row.detailUrl">{{ row.detailUrl }}</div>
        </template>
      </el-table-column>
      <el-table-column label="审核状态" width="110">
        <template #default="{ row }">
          <el-tag size="small" :type="auditType(row.auditStatus)">{{ auditLabel(row.auditStatus) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="上架状态" width="100">
        <template #default="{ row }">
          <el-tag size="small" :type="isOnSale(row) ? 'success' : 'info'" effect="plain">
            {{ isOnSale(row) ? '已上架' : '未上架' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="createTime" label="创建时间" width="170" />
      <el-table-column label="操作" width="360" fixed="right">
        <template #default="{ row }">
          <el-button size="small" link type="primary" @click="openEdit(row)">编辑</el-button>
          <el-button size="small" link type="info" @click="copyDetailLink(row)">复制站内详情链接</el-button>
          <el-button size="small" link type="danger" @click="doDelete(row)">删除</el-button>
          <el-button size="small" link type="warning" :disabled="row.auditStatus === 'PENDING'"
                     @click="doSubmit(row)">提交审核</el-button>
          <el-button size="small" link :type="isOnSale(row) ? 'info' : 'success'" @click="doToggleSale(row)">
            {{ isOnSale(row) ? '下架' : '上架' }}
          </el-button>
        </template>
      </el-table-column>
    </el-table>
    <el-empty v-if="!loading && !filteredRows.length" description="暂无商品，点击「新增商品」开始录入" :image-size="80" />

    <!-- 新增 / 编辑 -->
    <el-dialog v-model="dialogVisible" :title="editingId ? '编辑商品' : '新增商品'" width="640px" @closed="resetForm">
      <el-alert type="warning" :closable="false" show-icon class="mb"
                title="文案中不可出现「符合国标」「国标认证」「国家标准」等合规宣称，否则保存会被拒绝。" />
      <el-form ref="formRef" :model="form" :rules="rules" label-width="100px">
        <el-form-item label="商品标题" prop="title">
          <el-input v-model="form.title" placeholder="如：厨房防水涂料 5kg 装" clearable />
        </el-form-item>
        <el-form-item label="品类" prop="category">
          <el-input v-model="form.category" placeholder="如：防水材料" clearable />
        </el-form-item>
        <el-form-item label="规格" prop="spec">
          <el-input v-model="form.spec" placeholder="如：5kg/桶" clearable />
        </el-form-item>
        <el-form-item label="价格区间">
          <div class="price-row">
            <el-input-number v-model="form.priceMin" :min="0" :precision="2" :controls="false" placeholder="最低价" />
            <span class="sep">—</span>
            <el-input-number v-model="form.priceMax" :min="0" :precision="2" :controls="false" placeholder="最高价" />
          </div>
        </el-form-item>
        <el-form-item label="跳转 URL" prop="detailUrl">
          <el-input v-model="form.detailUrl" placeholder="如淘宝商品页链接；留空则业主端展示站内商品详情" clearable />
          <div class="field-tip">
            留空 → 业主端点「查看详情」进入统一站内详情终点；填写 http(s) 链接 → 直接跳转该地址。
            修改后业主端商城刷新即同步。
          </div>
        </el-form-item>
        <el-form-item label="图片链接" prop="imageUrl">
          <el-input v-model="form.imageUrl" placeholder="商品主图 URL（留空时前端显示占位图）" clearable />
        </el-form-item>
        <el-form-item label="详细介绍" prop="description">
          <el-input v-model="form.description" type="textarea" :rows="3"
                    placeholder="客观描述商品参数、材质与适用场景，勿使用合规宣称" />
        </el-form-item>

        <el-divider content-position="left">五维场景标签（可多选，支持自定义输入）</el-divider>
        <el-form-item v-for="dim in tagDimensions" :key="dim.type" :label="dim.label">
          <el-select v-model="tagSelection[dim.type]" multiple filterable allow-create default-first-option
                     :reserve-keyword="false" placeholder="选择或输入自定义标签" style="width: 100%">
            <el-option v-for="opt in dim.options" :key="opt" :label="opt" :value="opt" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Refresh, Search } from '@element-plus/icons-vue'
import {
  deleteMerchantProduct, merchantProducts, saveMerchantProduct,
  submitMerchantProduct, toggleMerchantProductSale
} from '@/api'

/** 五维场景标签固定选项（V2.8 数据约定） */
const TAG_OPTIONS = {
  SCENE: ['防水', '卫生间', '厨房', '泥木', '油漆', '软装', '验收', '售后'],
  MATERIAL: ['涂料', '卷材', '瓷砖', '板材', '五金'],
  BUDGET: ['≤5万', '5–15万', '15–30万', '≥30万'],
  LAYOUT: ['小户型', '通用户型', '大户型'],
  STYLE: ['极简', '原木', '新中式', '通用']
}
const tagDimensions = [
  { type: 'SCENE', label: '场景', options: TAG_OPTIONS.SCENE },
  { type: 'MATERIAL', label: '材料', options: TAG_OPTIONS.MATERIAL },
  { type: 'BUDGET', label: '预算', options: TAG_OPTIONS.BUDGET },
  { type: 'LAYOUT', label: '户型', options: TAG_OPTIONS.LAYOUT },
  { type: 'STYLE', label: '风格', options: TAG_OPTIONS.STYLE }
]
const AUDIT_MAP = {
  DRAFT: { label: '草稿', type: 'info' },
  PENDING: { label: '待审核', type: 'warning' },
  APPROVED: { label: '已通过', type: 'success' },
  REJECTED: { label: '已驳回', type: 'danger' }
}

const rows = ref([])
const loading = ref(false)
const keyword = ref('')
const filteredRows = computed(() => {
  const k = keyword.value.trim().toLowerCase()
  if (!k) return rows.value
  return rows.value.filter((r) => `${r.title || ''} ${r.category || ''}`.toLowerCase().includes(k))
})

const dialogVisible = ref(false)
const saving = ref(false)
const formRef = ref()
const editingId = ref(null)
const form = reactive({
  title: '', category: '', spec: '', priceMin: null, priceMax: null,
  detailUrl: '', imageUrl: '', description: ''
})
const tagSelection = reactive({ SCENE: [], MATERIAL: [], BUDGET: [], LAYOUT: [], STYLE: [] })
const rules = {
  title: [{ required: true, message: '请输入商品标题', trigger: 'blur' }],
  category: [{ required: true, message: '请输入品类', trigger: 'blur' }]
}

function auditLabel(status) {
  return AUDIT_MAP[status]?.label || status || '-'
}

function auditType(status) {
  return AUDIT_MAP[status]?.type || 'info'
}

/** saleStatus 兼容布尔 / 数值 / 字符串三种后端表示 */
function isOnSale(row) {
  const v = row.saleStatus
  return v === true || v === 1 || v === 'ON_SALE' || v === 'ON' || v === 'ONLINE'
}

function priceText(row) {
  return `${row.priceMin ?? '-'} ~ ${row.priceMax ?? '-'}`
}

onMounted(load)

async function load() {
  loading.value = true
  try {
    const list = await merchantProducts()
    rows.value = Array.isArray(list) ? list : []
  } finally {
    loading.value = false
  }
}

function resetTagSelection() {
  Object.keys(tagSelection).forEach((k) => { tagSelection[k] = [] })
}

function resetForm() {
  Object.assign(form, {
    title: '', category: '', spec: '', priceMin: null, priceMax: null,
    detailUrl: '', imageUrl: '', description: ''
  })
  resetTagSelection()
  editingId.value = null
  formRef.value?.clearValidate()
}

function openCreate() {
  resetForm()
  dialogVisible.value = true
}

function openEdit(row) {
  resetForm()
  editingId.value = row.id
  Object.assign(form, {
    title: row.title || '', category: row.category || '', spec: row.spec || '',
    priceMin: row.priceMin ?? null, priceMax: row.priceMax ?? null,
    detailUrl: row.detailUrl || '', imageUrl: row.imageUrl || '', description: row.description || ''
  })
  const tags = row.tags || []
  tags.forEach((t) => {
    if (tagSelection[t.tagType] && !tagSelection[t.tagType].includes(t.tagValue)) {
      tagSelection[t.tagType].push(t.tagValue)
    }
  })
  dialogVisible.value = true
}

/** 五维多选值 → 后端 [{tagType, tagValue}] */
function collectTags() {
  const tags = []
  Object.keys(tagSelection).forEach((type) => {
    tagSelection[type].forEach((value) => {
      if (value) tags.push({ tagType: type, tagValue: value })
    })
  })
  return tags
}

async function save() {
  try {
    await formRef.value.validate()
  } catch (e) {
    return
  }
  saving.value = true
  try {
    await saveMerchantProduct({ ...form, tags: collectTags() }, editingId.value)
    ElMessage.success(editingId.value ? '商品已更新，业主端商城刷新即可同步' : '商品已创建，可在业主端商城查看')
    dialogVisible.value = false
    load()
  } catch (e) {
    // 文案含合规宣称词时后端返回业务失败，拦截器已弹 message，这里再明确展示一次
    ElMessage.error(e.message || '保存失败')
  } finally {
    saving.value = false
  }
}

/** 复制业主端站内详情终点链接，便于用业主账号核对两端数据是否一致 */
async function copyDetailLink(row) {
  const link = `${window.location.origin}${window.location.pathname}#/mall/product/${row.id}`
  try {
    await navigator.clipboard.writeText(link)
    ElMessage.success('已复制站内详情链接，请用业主账号打开核对')
  } catch (e) {
    ElMessage.info(`站内详情链接：${link}`)
  }
}

async function doDelete(row) {
  await ElMessageBox.confirm(`确认删除商品「${row.title}」？删除后不可恢复。`, '删除商品', {
    type: 'warning', confirmButtonText: '确认删除'
  })
  await deleteMerchantProduct(row.id)
  ElMessage.success('已删除')
  load()
}

async function doSubmit(row) {
  await ElMessageBox.confirm(`确认将「${row.title}」提交管理员审核？`, '提交审核', { type: 'info' })
  try {
    await submitMerchantProduct(row.id)
    ElMessage.success('已提交审核')
    load()
  } catch (e) {
    ElMessage.error(e.message || '提交失败')
  }
}

async function doToggleSale(row) {
  const onSale = !isOnSale(row)
  await toggleMerchantProductSale(row.id, onSale)
  ElMessage.success(onSale ? '已上架' : '已下架')
  load()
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

.cell-link {
  margin-top: 4px;
  font-size: 11px;
  color: var(--ink-3);
  max-width: 170px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.field-tip {
  font-size: 11.5px;
  line-height: 1.6;
  color: var(--ink-3);
  margin-top: 4px;
}

.mb {
  margin-bottom: 14px;
}

.price-row {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
}

.sep {
  color: var(--ink-3);
}
</style>
