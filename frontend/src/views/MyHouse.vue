<template>
  <div class="house-page">
    <header class="topbar">
      <div class="brand" @click="router.push('/')">
        <div class="brand-logo">家</div>
        <div>
          <div class="brand-name">我的房屋</div>
          <div class="brand-sub">登记房屋参数，问答自动结合您家情况给建议</div>
        </div>
      </div>
      <nav class="nav">
        <button type="button" class="nav-item" @click="router.push('/')">智能问答</button>
        <button type="button" class="nav-item" @click="router.push('/hall')">问答大厅</button>
        <button type="button" class="nav-item" @click="router.push('/favorites')">我的收藏</button>
        <button type="button" class="nav-item active">我的房屋</button>
      </nav>
      <UserMenu />
    </header>

    <main class="body">
      <el-alert type="info" show-icon :closable="false" class="intro">
        <template #title>
          登记您的房屋参数后：① 问答页开启「结合我的房屋」，回答会针对您的户型/面积/预算给出建议；
          ② 每套房屋可一键生成<span class="em">基于国家标准溯源</span>的装修全流程建议清单。
        </template>
      </el-alert>

      <div class="columns">
        <!-- 已建成房屋 -->
        <section class="col">
          <div class="col-head">
            <h2><el-icon color="var(--brand)"><HomeFilled /></el-icon>已建成房屋</h2>
            <span class="col-sub">正在装修或已交付，问答默认优先使用</span>
            <el-button size="small" :icon="Plus" @click="openForm('BUILT')">添加</el-button>
          </div>
          <div v-loading="loading" class="col-body">
            <el-empty v-if="!loading && !builtHouses.length" description="还没有登记已建成房屋" :image-size="60" />
            <article v-for="h in builtHouses" :key="h.id" class="house-card">
              <div class="card-head">
                <span v-if="h.isDefault" class="default-tag">问答默认</span>
                <span class="title">{{ h.layout || '未填户型' }}</span>
                <span v-if="h.area" class="area">{{ h.area }}㎡</span>
              </div>
              <ul class="attrs">
                <li v-if="h.location">位置：{{ h.location }}</li>
                <li v-if="h.floorInfo">楼层：{{ h.floorInfo }}</li>
                <li v-if="h.budgetWan">预算：约 {{ h.budgetWan }} 万元</li>
                <li v-if="h.notes">备注：{{ h.notes }}</li>
              </ul>
              <div class="card-foot">
                <el-button size="small" type="primary" plain :loading="adviceLoading === h.id"
                           @click="getAdvice(h)">装修建议</el-button>
                <el-button v-if="!h.isDefault" size="small" text @click="setDefault(h)">设为默认</el-button>
                <el-button size="small" text @click="openForm(null, h)">编辑</el-button>
                <el-button size="small" text type="danger" @click="remove(h)">删除</el-button>
              </div>
            </article>
          </div>
        </section>

        <!-- 期望房屋 -->
        <section class="col">
          <div class="col-head">
            <h2><el-icon color="#8b6cd9"><MagicStick /></el-icon>期望房屋</h2>
            <span class="col-sub">计划购买/尚在挑选，用于提前规划</span>
            <el-button size="small" :icon="Plus" @click="openForm('EXPECTED')">添加</el-button>
          </div>
          <div v-loading="loading" class="col-body">
            <el-empty v-if="!loading && !expectedHouses.length" description="还没有登记期望房屋" :image-size="60" />
            <article v-for="h in expectedHouses" :key="h.id" class="house-card">
              <div class="card-head">
                <span v-if="h.isDefault" class="default-tag">问答默认</span>
                <span class="title">{{ h.layout || '未填户型' }}</span>
                <span v-if="h.area" class="area">{{ h.area }}㎡</span>
              </div>
              <ul class="attrs">
                <li v-if="h.location">位置：{{ h.location }}</li>
                <li v-if="h.floorInfo">楼层：{{ h.floorInfo }}</li>
                <li v-if="h.budgetWan">预算：约 {{ h.budgetWan }} 万元</li>
                <li v-if="h.notes">备注：{{ h.notes }}</li>
              </ul>
              <div class="card-foot">
                <el-button size="small" type="primary" plain :loading="adviceLoading === h.id"
                           @click="getAdvice(h)">装修建议</el-button>
                <el-button v-if="!h.isDefault" size="small" text @click="setDefault(h)">设为默认</el-button>
                <el-button size="small" text @click="openForm(null, h)">编辑</el-button>
                <el-button size="small" text type="danger" @click="remove(h)">删除</el-button>
              </div>
            </article>
          </div>
        </section>
      </div>
    </main>

    <!-- 新增/编辑对话框 -->
    <el-dialog v-model="dialog.visible" :title="dialog.form.id ? '编辑房屋档案' : '新增房屋档案'" width="520px">
      <el-form :model="dialog.form" label-width="92px">
        <el-form-item label="房屋类型">
          <el-radio-group v-model="dialog.form.houseType" :disabled="!!dialog.form.id">
            <el-radio value="BUILT">已建成房屋</el-radio>
            <el-radio value="EXPECTED">期望房屋</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="位置">
          <el-input v-model="dialog.form.location" placeholder="如：杭州市拱墅区 / 某某小区" maxlength="100" />
        </el-form-item>
        <el-form-item label="建筑面积">
          <el-input-number v-model="dialog.form.area" :min="10" :max="2000" :step="1" controls-position="right" />
          <span class="unit">㎡</span>
        </el-form-item>
        <el-form-item label="户型">
          <el-input v-model="dialog.form.layout" placeholder="如：三室两厅两卫" maxlength="50" />
        </el-form-item>
        <el-form-item label="楼层情况">
          <el-input v-model="dialog.form.floorInfo" placeholder="如：18层高层的15层，两梯四户" maxlength="100" />
        </el-form-item>
        <el-form-item label="装修预算">
          <el-input-number v-model="dialog.form.budgetWan" :min="0" :max="9999" :step="1" controls-position="right" />
          <span class="unit">万元</span>
        </el-form-item>
        <el-form-item label="特殊需求">
          <el-input v-model="dialog.form.notes" type="textarea" :rows="2"
                    placeholder="如：现代简约风格，家有老人小孩，重点关注防滑与环保" maxlength="500" show-word-limit />
        </el-form-item>
        <el-form-item label="问答默认">
          <el-switch v-model="dialog.form.isDefault" />
          <span class="unit">开启后，问答页「结合我的房屋」将使用该房屋</span>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>

    <!-- 装修建议抽屉：优先展示已保存的建议，不再每次点击都重新生成 -->
    <el-drawer v-model="advice.visible" title="个性化装修建议（国标溯源）" size="56%" :destroy-on-close="true">
      <div v-loading="advice.loading || advice.generating" class="advice-body">
        <el-alert type="success" show-icon :closable="false" class="advice-intro">
          <template #title>
            以下建议由您登记的房屋参数（{{ advice.house?.houseTypeText }}）自动组题，
            经知识库国标检索生成，每个结论可回查标准原文。
          </template>
        </el-alert>

        <div v-if="advice.result" class="advice-toolbar">
          <span class="advice-time">
            <el-icon><Clock /></el-icon>
            {{ fmtTime(advice.result.createTime) }} 生成
            <span class="advice-saved">（已保存，回看不消耗模型额度）</span>
          </span>
          <div class="advice-ops">
            <el-select v-if="advice.history.length > 1" v-model="advice.pickedId" size="small"
                       class="history-select" placeholder="历史记录" @change="pickHistory">
              <el-option v-for="h in advice.history" :key="h.id"
                         :label="fmtTime(h.createTime) + ' · ' + h.answerLength + '字'" :value="h.id" />
            </el-select>
            <el-button size="small" :icon="Refresh" :loading="advice.generating" @click="regenerate">
              重新生成
            </el-button>
          </div>
        </div>

        <template v-if="advice.result">
          <div class="advice-question">组题：{{ advice.result.question }}</div>
          <div class="advice-answer">{{ advice.result.answer }}</div>
          <SourceList :sources="advice.result.sources || []" />
        </template>

        <el-empty v-else-if="!advice.loading" description="还没有为这套房屋生成过装修建议">
          <el-button type="primary" :icon="MagicStick" :loading="advice.generating" @click="regenerate">
            立即生成（约 10 秒）
          </el-button>
        </el-empty>
      </div>
    </el-drawer>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Clock, HomeFilled, MagicStick, Plus, Refresh } from '@element-plus/icons-vue'
import UserMenu from '@/components/UserMenu.vue'
import SourceList from '@/components/SourceList.vue'
import {
  deleteHouse,
  houseAdvice,
  houseAdviceDetail,
  houseAdviceHistory,
  houseAdviceLatest,
  myHouses,
  saveHouse,
  updateHouse
} from '@/api'

const router = useRouter()
const loading = ref(false)
const saving = ref(false)
const adviceLoading = ref(null)
const houses = ref([])

const builtHouses = computed(() => houses.value.filter(h => h.houseType === 'BUILT'))
const expectedHouses = computed(() => houses.value.filter(h => h.houseType === 'EXPECTED'))

const dialog = reactive({
  visible: false,
  form: {}
})
const advice = reactive({
  visible: false,
  loading: false,
  generating: false,
  house: null,
  result: null,
  history: [],
  pickedId: null
})

async function reload() {
  loading.value = true
  try {
    houses.value = await myHouses()
  } finally {
    loading.value = false
  }
}

function openForm(houseType, house = null) {
  dialog.form = house
    ? { ...house, isDefault: house.isDefault === 1, area: Number(house.area), budgetWan: house.budgetWan == null ? undefined : Number(house.budgetWan) }
    : { houseType: houseType || 'BUILT', location: '', area: 89, layout: '', floorInfo: '', budgetWan: undefined, notes: '', isDefault: true }
  dialog.visible = true
}

async function save() {
  saving.value = true
  try {
    const payload = {
      houseType: dialog.form.houseType,
      location: dialog.form.location || null,
      area: dialog.form.area ?? null,
      layout: dialog.form.layout || null,
      floorInfo: dialog.form.floorInfo || null,
      budgetWan: dialog.form.budgetWan ?? null,
      notes: dialog.form.notes || null,
      isDefault: dialog.form.isDefault ? 1 : 0
    }
    if (dialog.form.id) {
      await updateHouse(dialog.form.id, payload)
      ElMessage.success('档案已更新')
    } else {
      await saveHouse(payload)
      ElMessage.success('档案已保存')
    }
    dialog.visible = false
    await reload()
  } finally {
    saving.value = false
  }
}

async function setDefault(house) {
  await updateHouse(house.id, {
    houseType: house.houseType, location: house.location, area: house.area,
    layout: house.layout, floorInfo: house.floorInfo, budgetWan: house.budgetWan,
    notes: house.notes, isDefault: 1
  })
  ElMessage.success('已设为问答默认房屋')
  await reload()
}

async function remove(house) {
  await ElMessageBox.confirm('删除后不可恢复，确定删除这套房屋档案吗？', '删除确认', { type: 'warning' })
  await deleteHouse(house.id)
  ElMessage.success('已删除')
  await reload()
}

/** 打开建议抽屉：先取已保存的最新建议（有就直接展示，零模型消耗），没有才提示生成 */
async function getAdvice(house) {
  advice.visible = true
  advice.house = house
  advice.result = null
  advice.history = []
  advice.pickedId = null
  advice.loading = true
  adviceLoading.value = house.id
  try {
    const [latest, history] = await Promise.all([
      houseAdviceLatest(house.id),
      houseAdviceHistory(house.id)
    ])
    advice.result = latest || null
    advice.history = history || []
    advice.pickedId = latest?.id ?? null
  } catch (e) {
    // 取历史失败不阻塞页面：降级为"可手动生成"
    advice.result = null
  } finally {
    advice.loading = false
    adviceLoading.value = null
  }
}

/** 重新生成一条建议并落库（会消耗一次模型调用） */
async function regenerate() {
  if (!advice.house) return
  advice.generating = true
  try {
    const data = await houseAdvice(advice.house.id)
    advice.result = data
    advice.pickedId = data.id
    advice.history = (await houseAdviceHistory(advice.house.id)) || []
    ElMessage.success('建议已生成并保存')
  } finally {
    advice.generating = false
  }
}

/** 从历史下拉里切换查看某一条 */
async function pickHistory(id) {
  if (!id) return
  advice.loading = true
  try {
    advice.result = await houseAdviceDetail(id)
  } finally {
    advice.loading = false
  }
}

function fmtTime(t) {
  if (!t) return ''
  return String(t).replace('T', ' ').slice(0, 16)
}

onMounted(reload)
</script>

<style scoped>
.house-page {
  min-height: 100vh;
  background: var(--bg, #f6f5f2);
}

.topbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 14px 28px;
  background: #fff;
  border-bottom: 1px solid var(--line);
}

.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  cursor: pointer;
}

.brand-logo {
  width: 38px;
  height: 38px;
  border-radius: 10px;
  background: var(--brand);
  color: #fff;
  display: flex;
  align-items: center;
  justify-content: center;
  font-weight: 700;
  font-size: 18px;
}

.brand-name {
  font-size: 15px;
  font-weight: 700;
  color: var(--ink-1);
}

.brand-sub {
  font-size: 11.5px;
  color: var(--ink-3);
}

.nav {
  display: flex;
  gap: 4px;
}

.nav-item {
  border: none;
  background: transparent;
  padding: 8px 14px;
  border-radius: 8px;
  font-size: 13.5px;
  color: var(--ink-2);
  cursor: pointer;
}

.nav-item:hover {
  background: var(--brand-light);
}

.nav-item.active {
  background: var(--brand-light);
  color: var(--brand-dark);
  font-weight: 600;
}

.body {
  max-width: 1080px;
  margin: 0 auto;
  padding: 24px 20px 48px;
}

.intro {
  margin-bottom: 18px;
}

.em {
  color: var(--brand-dark);
  font-weight: 600;
}

.columns {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 18px;
}

@media (max-width: 820px) {
  .columns {
    grid-template-columns: 1fr;
  }
}

.col {
  background: #fff;
  border: 1px solid var(--line);
  border-radius: 14px;
  overflow: hidden;
}

.col-head {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 14px 16px;
  border-bottom: 1px solid var(--line);
}

.col-head h2 {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 15px;
  color: var(--ink-1);
  margin: 0;
}

.col-sub {
  font-size: 11.5px;
  color: var(--ink-3);
  flex: 1;
}

.col-body {
  padding: 14px 16px;
  min-height: 200px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.house-card {
  border: 1px solid var(--line);
  border-radius: 10px;
  padding: 12px 14px;
  background: #fcfbf9;
}

.card-head {
  display: flex;
  align-items: center;
  gap: 8px;
}

.default-tag {
  font-size: 11px;
  color: #fff;
  background: var(--brand);
  padding: 1px 8px;
  border-radius: 4px;
}

.title {
  font-size: 14.5px;
  font-weight: 700;
  color: var(--ink-1);
}

.area {
  font-size: 12.5px;
  color: var(--brand-dark);
  background: var(--brand-light);
  padding: 1px 8px;
  border-radius: 4px;
}

.attrs {
  margin: 8px 0;
  padding: 0;
  list-style: none;
  font-size: 12.5px;
  color: var(--ink-2);
  line-height: 1.9;
}

.card-foot {
  display: flex;
  flex-wrap: wrap;
  gap: 2px;
}

.unit {
  margin-left: 8px;
  font-size: 12px;
  color: var(--ink-3);
}

.advice-body {
  padding: 0 4px;
}

.advice-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px;
  margin: 4px 0 10px;
  padding: 8px 12px;
  background: #fff;
  border: 1px solid var(--line);
  border-radius: 8px;
}

.advice-time {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12.5px;
  color: var(--ink-2);
}

.advice-saved {
  color: #1f9e6b;
}

.advice-ops {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.history-select {
  width: 190px;
}

.advice-intro {
  margin-bottom: 14px;
}

.advice-question {
  font-size: 12.5px;
  color: var(--ink-3);
  margin-bottom: 10px;
  padding: 8px 12px;
  background: #f6f5f2;
  border-radius: 8px;
}

.advice-answer {
  font-size: 14px;
  line-height: 1.85;
  color: var(--ink-1);
  white-space: pre-wrap;
  margin-bottom: 12px;
}
</style>
