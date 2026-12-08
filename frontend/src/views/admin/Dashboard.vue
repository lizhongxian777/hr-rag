<template>
  <div>
    <div class="stat-grid">
      <div v-for="card in cards" :key="card.label" class="stat-card">
        <div class="stat-icon" :style="{ background: card.bg, color: card.color }">
          <el-icon :size="20"><component :is="card.icon" /></el-icon>
        </div>
        <div class="stat-main">
          <div class="stat-value">{{ card.value }}</div>
          <div class="stat-label">{{ card.label }}</div>
        </div>
      </div>
    </div>

    <div class="two-col">
      <div class="page-card">
        <h3 class="card-title">知识库健康度</h3>
        <div class="health-row">
          <span>已入库文档</span>
          <b>{{ health.indexedDocs || 0 }}</b>
        </div>
        <el-progress :percentage="health.embedRate || 0" :stroke-width="10" color="#b9722f"
                     :format="() => `向量化 ${health.embedRate || 0}%`" />
        <div class="health-row">
          <span>切片启用率</span>
          <b>{{ health.enabledRate || 0 }}%</b>
        </div>
        <el-progress :percentage="health.enabledRate || 0" :stroke-width="10" color="#4e5969" />
        <div class="health-detail">
          切片总数 {{ health.chunkTotal || 0 }} · 启用 {{ health.enabledChunks || 0 }} · 已向量化 {{ health.embeddedChunks || 0 }}
        </div>
      </div>

      <div class="page-card">
        <div class="card-head">
          <h3 class="card-title">依赖组件自检</h3>
          <el-button text :icon="Refresh" @click="loadComponents">刷新</el-button>
        </div>
        <div class="comp-row">
          <span class="dot" :class="comp.qdrant?.available ? 'ok' : 'bad'"></span>
          Qdrant 向量库
          <span class="comp-value">{{ comp.qdrant?.available ? '正常' : '不可用' }} · {{ comp.qdrant?.points ?? 0 }} 点</span>
        </div>
        <div class="comp-row">
          <span class="dot ok"></span>
          BGE-M3 向量化
          <span class="comp-value">{{ comp.embedding?.model }} · {{ comp.embedding?.dimension }} 维</span>
        </div>
        <div class="comp-row">
          <span class="dot" :class="comp.rerank?.enabled ? 'ok' : 'bad'"></span>
          CrossEncoder 重排
          <span class="comp-value">{{ comp.rerank?.model }}</span>
        </div>
        <div class="comp-row">
          <span class="dot ok"></span>
          BM25 内存索引
          <span class="comp-value">{{ comp.bm25?.chunks ?? 0 }} 切片 / {{ comp.bm25?.terms ?? 0 }} 词项</span>
        </div>
      </div>
    </div>

    <div class="page-card">
      <h3 class="card-title">近 7 天问答量</h3>
      <div v-if="daily.length" class="bars">
        <div v-for="item in daily" :key="item.day" class="bar-item">
          <div class="bar" :style="{ height: barHeight(item.total) + 'px' }"></div>
          <div class="bar-value">{{ item.total }}</div>
          <div class="bar-label">{{ String(item.day).slice(5) }}</div>
        </div>
      </div>
      <el-empty v-else description="暂无问答数据" :image-size="70" />
    </div>

    <div class="trend-grid">
      <div class="page-card">
        <h3 class="card-title">问答量与零命中率（近 14 天）</h3>
        <div ref="trendAskEl" class="chart"></div>
      </div>
      <div class="page-card">
        <h3 class="card-title">平均耗时与平均引用数（近 14 天）</h3>
        <div ref="trendQualityEl" class="chart"></div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { ChatLineSquare, DataLine, Files, Refresh, Stamp, User } from '@element-plus/icons-vue'
import * as echarts from 'echarts'
import { components, knowledgeHealth, statsOverview, statsTrends } from '@/api'

const stats = ref({})
const health = ref({})
const comp = ref({})
const daily = computed(() => stats.value.dailyAnswers || [])

const cards = computed(() => [
  { label: '文档总数', value: stats.value.docTotal ?? 0, icon: Files, bg: '#f6e9dc', color: '#b9722f' },
  { label: '已入库文档', value: stats.value.docIndexed ?? 0, icon: DataLine, bg: '#e8f3ec', color: '#2f9e44' },
  { label: '待审核文档', value: stats.value.docPending ?? 0, icon: Stamp, bg: '#fff4e6', color: '#e8590c' },
  { label: '切片总数', value: stats.value.chunkTotal ?? 0, icon: DataLine, bg: '#eef2ff', color: '#4263eb' },
  { label: '注册用户', value: stats.value.userTotal ?? 0, icon: User, bg: '#f3f0ff', color: '#7048e8' },
  { label: '累计回答', value: stats.value.answerTotal ?? 0, icon: ChatLineSquare, bg: '#e3fafc', color: '#0b7285' }
])

function barHeight(total) {
  const max = Math.max(...daily.value.map((d) => Number(d.total) || 0), 1)
  return Math.max(8, Math.round((Number(total) / max) * 120))
}

/* ---------------- 每日趋势图（echarts） ---------------- */
const trendAskEl = ref(null)
const trendQualityEl = ref(null)
let chartAsk = null
let chartQuality = null

function fillDays(points, days = 14) {
  // 补齐无数据的日期，折线图才不会断档
  const byDay = {}
  ;(points || []).forEach((p) => { byDay[p.day] = p })
  const out = []
  const today = new Date()
  for (let i = days - 1; i >= 0; i--) {
    const d = new Date(today.getTime() - i * 86400000)
    const key = d.toISOString().slice(0, 10)
    out.push(byDay[key] || { day: key, answers: 0, noHit: 0, avgLatencyMs: 0, avgSources: 0 })
  }
  return out
}

async function loadTrends() {
  let data
  try {
    data = await statsTrends(14)
  } catch (e) {
    return
  }
  const pts = fillDays(data.points || [])
  const labels = pts.map((p) => String(p.day).slice(5))
  await nextTick()
  if (trendAskEl.value) {
    chartAsk = chartAsk || echarts.init(trendAskEl.value)
    chartAsk.setOption({
      grid: { left: 40, right: 40, top: 30, bottom: 24 },
      tooltip: { trigger: 'axis' },
      xAxis: { type: 'category', data: labels },
      yAxis: [
        { type: 'value', name: '回答量', minInterval: 1 },
        { type: 'value', name: '零命中率', max: 1, axisLabel: { formatter: (v) => Math.round(v * 100) + '%' } }
      ],
      series: [
        { name: '回答量', type: 'bar', data: pts.map((p) => p.answers), itemStyle: { color: '#4263eb' }, barMaxWidth: 22 },
        {
          name: '零命中率', type: 'line', yAxisIndex: 1, smooth: true,
          data: pts.map((p) => (p.answers ? Number((p.noHit / p.answers).toFixed(3)) : 0)),
          itemStyle: { color: '#e8590c' }
        }
      ]
    })
  }
  if (trendQualityEl.value) {
    chartQuality = chartQuality || echarts.init(trendQualityEl.value)
    chartQuality.setOption({
      grid: { left: 48, right: 40, top: 30, bottom: 24 },
      tooltip: { trigger: 'axis' },
      xAxis: { type: 'category', data: labels },
      yAxis: [
        { type: 'value', name: '耗时(ms)' },
        { type: 'value', name: '引用数', minInterval: 1 }
      ],
      series: [
        { name: '平均耗时', type: 'line', smooth: true, data: pts.map((p) => p.avgLatencyMs), itemStyle: { color: '#0b7285' } },
        { name: '平均引用数', type: 'line', yAxisIndex: 1, smooth: true, data: pts.map((p) => p.avgSources), itemStyle: { color: '#2f9e44' } }
      ]
    })
  }
}

function onResize() {
  chartAsk && chartAsk.resize()
  chartQuality && chartQuality.resize()
}

async function loadComponents() {
  try {
    comp.value = await components()
  } catch (e) {
    comp.value = {}
  }
}

onMounted(async () => {
  try {
    stats.value = await statsOverview()
    health.value = await knowledgeHealth()
  } catch (e) {
    // 权限不足时静默
  }
  await loadComponents()
  await loadTrends()
  window.addEventListener('resize', onResize)
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize)
  chartAsk && chartAsk.dispose()
  chartQuality && chartQuality.dispose()
})
</script>

<style scoped>
.stat-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(160px, 1fr));
  gap: 12px;
  margin-bottom: 14px;
}

.stat-card {
  background: #fff;
  border-radius: var(--radius);
  box-shadow: var(--shadow);
  padding: 16px;
  display: flex;
  align-items: center;
  gap: 12px;
}

.stat-icon {
  width: 42px;
  height: 42px;
  border-radius: 10px;
  display: flex;
  align-items: center;
  justify-content: center;
}

.stat-value {
  font-size: 22px;
  font-weight: 700;
  line-height: 1.2;
}

.stat-label {
  font-size: 12px;
  color: var(--ink-3);
}

.two-col {
  display: grid;
  grid-template-columns: 1.1fr 1fr;
  gap: 14px;
  margin-bottom: 14px;
}

.card-title {
  margin: 0 0 14px;
  font-size: 14.5px;
  font-weight: 600;
}

.card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.health-row {
  display: flex;
  justify-content: space-between;
  font-size: 13px;
  color: var(--ink-2);
  margin: 12px 0 6px;
}

.health-detail {
  margin-top: 14px;
  font-size: 12px;
  color: var(--ink-3);
}

.comp-row {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  padding: 9px 0;
  border-bottom: 1px dashed var(--line);
}

.comp-row:last-child {
  border-bottom: none;
}

.comp-value {
  margin-left: auto;
  color: var(--ink-3);
  font-size: 12px;
}

.dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: #adb5bd;
}

.dot.ok {
  background: #2f9e44;
}

.dot.bad {
  background: #e03131;
}

.bars {
  display: flex;
  align-items: flex-end;
  gap: 18px;
  height: 170px;
  padding: 6px 8px 0;
}

.bar-item {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: flex-end;
}

.bar {
  width: 60%;
  max-width: 44px;
  background: linear-gradient(180deg, #d89a5b, #b9722f);
  border-radius: 6px 6px 0 0;
  min-height: 8px;
}

.bar-value {
  font-size: 12px;
  margin-top: 4px;
}

.bar-label {
  font-size: 11px;
  color: var(--ink-3);
}

@media (max-width: 1000px) {
  .two-col {
    grid-template-columns: 1fr;
  }
}
</style>

<style scoped>
.trend-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(340px, 1fr));
  gap: 12px;
  margin-top: 14px;
}
.chart { width: 100%; height: 260px; }
</style>
