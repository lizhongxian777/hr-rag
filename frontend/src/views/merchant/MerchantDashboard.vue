<template>
  <div>
    <!-- V2.8：向 AI 询问业主需求 -->
    <div class="page-card insight-card">
      <div class="card-head">
        <h3 class="card-title">向 AI 询问业主需求</h3>
        <span class="disclaimer">回答为系统基于检索内容的生成结果，非市场调研结论，仅供经营参考。</span>
      </div>
      <div class="ask-row">
        <el-input v-model="question" placeholder="例如：近期业主最关注哪些防水场景？" clearable
                  @keyup.enter="askInsight">
          <template #append>
            <el-button type="primary" :icon="ChatDotRound" :loading="asking" @click="askInsight">询问</el-button>
          </template>
        </el-input>
      </div>
      <el-alert v-if="answer" type="success" :closable="false" class="answer-box" title="AI 回答">
        <template #default>
          <div class="answer-text">{{ answer }}</div>
          <div class="answer-meta">
            <span v-if="insightModel">模型：{{ insightModel }}</span>
            <span v-if="insightLatency">耗时：{{ insightLatency }} ms</span>
            <span class="disclaimer">非市场调研结论，请结合实际经营判断。</span>
          </div>
        </template>
      </el-alert>
      <el-empty v-else description="输入问题，获取基于业主问答数据的解读" :image-size="60" />

      <div v-if="history.length" class="history">
        <div class="history-title">历史提问</div>
        <el-timeline>
          <el-timeline-item v-for="(h, i) in history" :key="h.id || i" :timestamp="h.createTime"
                            placement="top" size="small">
            <div class="history-q">{{ h.question || h.metricsJson || '历史提问' }}</div>
            <div class="history-a">{{ h.answer }}</div>
          </el-timeline-item>
        </el-timeline>
      </div>
    </div>

    <!-- 需求趋势看板 -->
    <div class="page-head">
      <div>
        <h2 class="page-title">需求趋势看板</h2>
        <p class="page-desc">近 {{ days }} 日业主问答聚合 · 样本量 {{ sampleSize }}</p>
      </div>
      <el-radio-group v-model="days" @change="loadDashboard">
        <el-radio-button :value="7">近 7 日</el-radio-button>
        <el-radio-button :value="30">近 30 日</el-radio-button>
      </el-radio-group>
    </div>

    <div v-loading="chartLoading" class="board">
      <el-alert v-if="loaded && !enough" type="warning" show-icon :closable="false" class="notice"
                title="样本量不足，暂不展示聚合结论"
                description="当前周期内的业主问答样本过少，为避免误导性结论，暂不渲染统计图表。" />

      <div v-if="loaded && enough" class="chart-grid">
        <div class="page-card">
          <h3 class="card-title">热门场景 Top</h3>
          <div ref="sceneEl" class="chart"></div>
        </div>
        <div class="page-card">
          <h3 class="card-title">意向品类 Top</h3>
          <div ref="categoryEl" class="chart"></div>
        </div>
        <div class="page-card wide">
          <h3 class="card-title">高频问题 Top10</h3>
          <div ref="questionEl" class="chart chart-tall"></div>
        </div>
        <div class="page-card">
          <h3 class="card-title">预算档分布</h3>
          <div ref="budgetEl" class="chart"></div>
        </div>
        <div class="page-card">
          <h3 class="card-title">户型分布</h3>
          <div ref="layoutEl" class="chart"></div>
        </div>
        <div class="page-card">
          <h3 class="card-title">商品点击 Top</h3>
          <div ref="clickEl" class="chart"></div>
        </div>
        <div class="page-card wide">
          <h3 class="card-title">近 {{ days }} 日问题量趋势</h3>
          <div ref="trendEl" class="chart"></div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { ChatDotRound } from '@element-plus/icons-vue'
import * as echarts from 'echarts'
import { merchantDashboard, merchantInsight, merchantInsights } from '@/api'

const days = ref(7)
const loaded = ref(false)
const enough = ref(false)
const sampleSize = ref(0)
const chartLoading = ref(false)
let dashboardData = {}

/* AI 询问 */
const question = ref('')
const asking = ref(false)
const answer = ref('')
const insightModel = ref('')
const insightLatency = ref(0)
const history = ref([])

/* 图表 DOM 与实例 */
const sceneEl = ref(null)
const categoryEl = ref(null)
const questionEl = ref(null)
const budgetEl = ref(null)
const layoutEl = ref(null)
const clickEl = ref(null)
const trendEl = ref(null)
const charts = {}

function disposeCharts() {
  Object.keys(charts).forEach((k) => {
    charts[k]?.dispose()
    delete charts[k]
  })
}

function mountChart(key, elRef, option) {
  if (!elRef.value) return
  charts[key] = echarts.init(elRef.value)
  charts[key].setOption(option)
}

function labels(list) {
  return (list || []).map((i) => i.label)
}

function values(list) {
  return (list || []).map((i) => Number(i.value) || 0)
}

function barOption(list, color, horizontal = false) {
  const data = list || []
  if (horizontal) {
    // 横向条形图：Top10 问题，倒序让最高值在最上方
    const rows = [...data].slice(0, 10).reverse()
    return {
      grid: { left: 160, right: 30, top: 12, bottom: 24 },
      tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' } },
      xAxis: { type: 'value', minInterval: 1 },
      yAxis: {
        type: 'category',
        data: rows.map((i) => {
          const s = String(i.label ?? '')
          return s.length > 18 ? s.slice(0, 18) + '…' : s
        })
      },
      series: [{
        type: 'bar',
        data: rows.map((i) => Number(i.value) || 0),
        itemStyle: { color },
        barMaxWidth: 18
      }]
    }
  }
  return {
    grid: { left: 40, right: 20, top: 20, bottom: 60 },
    tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' } },
    xAxis: { type: 'category', data: labels(data), axisLabel: { interval: 0, rotate: 28 } },
    yAxis: { type: 'value', minInterval: 1 },
    series: [{ type: 'bar', data: values(data), itemStyle: { color }, barMaxWidth: 28 }]
  }
}

function pieOption(list) {
  return {
    tooltip: { trigger: 'item', formatter: '{b}: {c} ({d}%)' },
    legend: { bottom: 0, type: 'scroll' },
    series: [{
      type: 'pie',
      radius: ['38%', '65%'],
      center: ['50%', '44%'],
      data: (list || []).map((i) => ({ name: i.label, value: Number(i.value) || 0 })),
      label: { formatter: '{b}\n{d}%' }
    }]
  }
}

function trendOption(list) {
  const rows = list || []
  return {
    grid: { left: 45, right: 45, top: 30, bottom: 30 },
    tooltip: { trigger: 'axis' },
    legend: { data: ['问题量', '点击量'], top: 0 },
    xAxis: { type: 'category', data: rows.map((i) => String(i.date).slice(5)) },
    yAxis: [
      { type: 'value', name: '问题量', minInterval: 1 },
      { type: 'value', name: '点击量', minInterval: 1 }
    ],
    series: [
      {
        name: '问题量', type: 'line', smooth: true,
        data: rows.map((i) => Number(i.questionCount) || 0),
        itemStyle: { color: '#1f6f8b' }, areaStyle: { opacity: 0.08 }
      },
      {
        name: '点击量', type: 'line', smooth: true, yAxisIndex: 1,
        data: rows.map((i) => Number(i.clickCount) || 0),
        itemStyle: { color: '#e8590c' }
      }
    ]
  }
}

async function renderCharts() {
  disposeCharts()
  await nextTick()
  mountChart('scene', sceneEl, barOption(dashboardData.topScenes, '#1f6f8b'))
  mountChart('category', categoryEl, barOption(dashboardData.topCategories, '#2f9e44'))
  mountChart('question', questionEl, barOption(dashboardData.topQuestions, '#e8590c', true))
  mountChart('budget', budgetEl, pieOption(dashboardData.topBudgets))
  mountChart('layout', layoutEl, pieOption(dashboardData.topLayouts))
  mountChart('click', clickEl, barOption(dashboardData.productClicks, '#7048e8'))
  mountChart('trend', trendEl, trendOption(dashboardData.trend))
}

async function loadDashboard() {
  chartLoading.value = true
  try {
    const data = await merchantDashboard(days.value)
    dashboardData = data || {}
    sampleSize.value = data?.sampleSize ?? 0
    enough.value = data?.enough === true
  } catch (e) {
    dashboardData = {}
    enough.value = false
    sampleSize.value = 0
  } finally {
    loaded.value = true
    chartLoading.value = false
  }
  if (enough.value) await renderCharts()
  else disposeCharts()
}

function onResize() {
  Object.values(charts).forEach((c) => c && c.resize())
}

async function loadHistory() {
  try {
    const list = await merchantInsights()
    history.value = Array.isArray(list) ? list : []
  } catch (e) {
    history.value = []
  }
}

async function askInsight() {
  const q = question.value.trim()
  if (!q) {
    ElMessage.warning('请输入要询问的问题')
    return
  }
  asking.value = true
  try {
    const res = await merchantInsight({ question: q })
    answer.value = res?.answer || '暂无回答'
    insightModel.value = res?.model || ''
    insightLatency.value = res?.latencyMs ?? 0
    question.value = ''
    await loadHistory()
  } catch (e) {
    ElMessage.error(e.message || '询问失败')
  } finally {
    asking.value = false
  }
}

onMounted(async () => {
  window.addEventListener('resize', onResize)
  await Promise.all([loadDashboard(), loadHistory()])
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize)
  disposeCharts()
})
</script>

<style scoped>
.insight-card {
  margin-bottom: 14px;
}

.card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}

.card-title {
  margin: 0 0 14px;
  font-size: 14.5px;
  font-weight: 600;
}

.disclaimer {
  font-size: 12px;
  color: var(--ink-3);
}

.ask-row {
  margin-bottom: 14px;
}

.answer-box {
  margin-bottom: 10px;
}

.answer-meta {
  margin-top: 10px;
  font-size: 12px;
  color: var(--ink-3);
  display: flex;
  gap: 14px;
  flex-wrap: wrap;
}

.history {
  margin-top: 14px;
  border-top: 1px dashed var(--line);
  padding-top: 12px;
}

.history-title {
  font-size: 13px;
  font-weight: 600;
  margin-bottom: 10px;
}

.history-q {
  font-size: 13px;
  font-weight: 600;
}

.history-a {
  font-size: 12.5px;
  color: var(--ink-2);
  white-space: pre-wrap;
  margin-top: 4px;
}

.page-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  margin-bottom: 14px;
}

.notice {
  margin-bottom: 14px;
}

.chart-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 14px;
}

.chart-grid .wide {
  grid-column: 1 / -1;
}

.chart {
  width: 100%;
  height: 260px;
}

.chart-tall {
  height: 320px;
}

@media (max-width: 1000px) {
  .chart-grid {
    grid-template-columns: 1fr;
  }
}
</style>
