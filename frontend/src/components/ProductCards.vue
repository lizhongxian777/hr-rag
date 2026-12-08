<template>
  <el-card v-if="products && products.length" class="pc-card" shadow="never" :body-style="{ padding: '0' }">
    <template #header>
      <div class="pc-header" @click="expanded = !expanded">
        <div class="pc-title">
          <el-icon><ShoppingCart /></el-icon>
          <span>相关商品推荐 · {{ products.length }} 件</span>
          <span class="pc-badge">商家提供 · 非国标依据</span>
        </div>
        <div class="pc-right">
          <span class="pc-disclaimer">商家自主提供的商品信息，不属于国家标准条文，不构成国标符合性背书</span>
          <el-icon class="pc-arrow" :class="{ folded: !expanded }"><ArrowDown /></el-icon>
        </div>
      </div>
    </template>

    <div v-show="expanded" class="pc-body">
      <article v-for="(p, i) in products" :key="p.id ?? i" class="pc-item">
        <div class="pc-item-head">
          <span class="pc-name">{{ p.title }}</span>
          <span class="pc-score">相关度 {{ fmtScore(p.matchScore) }}</span>
        </div>
        <div class="pc-meta">
          <span>商家：{{ p.merchantName || '—' }}</span>
          <span v-if="p.category">品类：{{ p.category }}</span>
        </div>
        <div class="pc-price">{{ fmtPrice(p.priceMin, p.priceMax) }}</div>
        <div v-if="groupedTags(p.tags).length" class="pc-tags">
          <div v-for="g in groupedTags(p.tags)" :key="g.label" class="pc-tag-group">
            <span class="pc-tag-type">{{ g.label }}</span>
            <el-tag v-for="(v, vi) in g.values" :key="vi" size="small" effect="plain" class="pc-tag">{{ v }}</el-tag>
          </div>
        </div>
        <p v-if="p.reason" class="pc-reason">匹配理由：{{ p.reason }}</p>
        <div class="pc-foot">
          <!-- V2.9：统一分流——有外链外跳，无外链进入站内商品详情终点 -->
          <button type="button" class="pc-detail" @click="open(p, i)">{{ detailButtonText(p) }}</button>
          <button v-if="p.merchantId" type="button" class="pc-contact" @click="contact(p)">联系商家</button>
        </div>
      </article>
    </div>
  </el-card>
</template>

<script setup>
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { ArrowDown, ShoppingCart } from '@element-plus/icons-vue'
import { dmStart, trackProductClick } from '@/api'
import { detailButtonText, openProduct } from '@/utils/product'

const router = useRouter()

const props = defineProps({
  products: { type: Array, default: () => [] },
  messageId: { type: Number, default: null },
  question: { type: String, default: '' }
})

/** 默认展开；点击标题栏可折叠，避免历史消息里的商品区过长 */
const expanded = ref(true)

/** 后端标签类型编码 → 中文类型名；未识别的类型原样展示 */
const TAG_TYPE_LABELS = {
  SCENE: '场景', CATEGORY: '品类', BUDGET: '预算', LAYOUT: '户型', STYLE: '风格',
  BRAND: '品牌', MATERIAL: '材质', FEATURE: '特点', CERT: '认证', CERTIFICATION: '认证',
  PROMOTION: '促销', COLOR: '颜色', SIZE: '尺寸', SERIES: '系列', FUNCTION: '功能'
}
function tagTypeLabel(type) {
  return TAG_TYPE_LABELS[type] || type || '标签'
}

/** 按 tagType 分组，组首显示中文类型名 */
function groupedTags(tags) {
  const map = new Map()
  for (const t of tags || []) {
    if (!t || t.tagValue == null || t.tagValue === '') continue
    const key = t.tagType || '其他'
    if (!map.has(key)) map.set(key, [])
    map.get(key).push(t.tagValue)
  }
  return Array.from(map, ([type, values]) => ({ label: tagTypeLabel(type), values }))
}

/** 相关度始终显示 3 位小数，不用 '-' 占位 */
function fmtScore(v) {
  const n = Number(v)
  return Number.isFinite(n) ? n.toFixed(3) : (0).toFixed(3)
}

function fmtPrice(min, max) {
  const a = Number(min), b = Number(max)
  const lo = Number.isFinite(a) ? a : null
  const hi = Number.isFinite(b) ? b : null
  const yuan = (n) => '¥' + Number(n).toLocaleString('zh-CN', { maximumFractionDigits: 2 })
  if (lo != null && hi != null) return lo === hi ? yuan(lo) : `${yuan(lo)} ~ ${yuan(hi)}`
  if (lo != null) return `${yuan(lo)} 起`
  if (hi != null) return `${yuan(hi)} 以内`
  return '价格面议'
}

/** 从提问里粗略推断场景；推断不出来按要求传空字符串 */
const SCENE_KEYWORDS = [
  { scene: '厨房', words: ['厨房', '橱柜', '灶台', '油烟'] },
  { scene: '卫生间', words: ['卫生间', '卫浴', '浴室', '马桶', '防水'] },
  { scene: '客厅', words: ['客厅', '沙发', '电视墙'] },
  { scene: '卧室', words: ['卧室', '衣柜', '床垫'] },
  { scene: '阳台', words: ['阳台'] }
]
function guessScene(q) {
  const text = String(q || '')
  for (const s of SCENE_KEYWORDS) {
    if (s.words.some((w) => text.includes(w))) return s.scene
  }
  return ''
}

function track(p, i) {
  // 埋点失败不影响打开商品详情，fire-and-forget
  trackProductClick({
    productId: p.id,
    messageId: props.messageId,
    source: 'CHAT',
    scene: guessScene(props.question),
    position: i + 1
  }).catch(() => {})
}

/** V2.9：与业主商城共用同一套详情分流逻辑，避免问答卡片出现「暂无详情链接」死路 */
function open(p, i) {
  const mode = openProduct(p, router, ElMessage)
  if (mode === 'EXTERNAL' || mode === 'INTERNAL') track(p, i)
}

/** 从问答商品卡片直接发起与该商家的一对一会话 */
async function contact(p) {
  try {
    const conv = await dmStart({
      merchantId: p.merchantId,
      productId: p.id,
      content: `您好，我想咨询「${p.title}」的价格与适用性。`
    })
    router.push({ path: '/messages', query: { c: conv.id } })
  } catch (e) {
    ElMessage.error(e.message || '发起会话失败')
  }
}
</script>

<style scoped>
/* 与国标溯源区（暖棕 + #fcfbf9）明显区分：冷青绿边框、不同标题色、浅绿背景 */
.pc-card {
  margin-top: 10px;
  border: 1px solid #bfe3d8;
  border-radius: 10px;
  background: #f3fbf8;
  overflow: hidden;
}
.pc-card :deep(.el-card__header) {
  padding: 10px 12px;
  border-bottom: 1px solid #d9efe7;
  background: #eaf8f2;
}
.pc-card :deep(.el-card__body) {
  padding: 0;
}
.pc-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  cursor: pointer;
}
.pc-title {
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 13px;
  font-weight: 600;
  color: #0f766e;
}
.pc-badge {
  font-size: 11px;
  font-weight: 600;
  color: #0f766e;
  background: #d3f0e5;
  border: 1px solid #a9ddcb;
  border-radius: 10px;
  padding: 1px 8px;
}
.pc-right {
  display: flex;
  align-items: center;
  gap: 6px;
}
.pc-disclaimer {
  font-size: 11px;
  color: #5b8d81;
}
.pc-arrow {
  transition: transform 0.2s;
  color: #0f766e;
}
.pc-arrow.folded {
  transform: rotate(-90deg);
}
.pc-body {
  padding: 4px 12px 10px;
}
.pc-item {
  padding: 10px 2px;
  border-bottom: 1px dashed #d9efe7;
}
.pc-item:last-child {
  border-bottom: none;
}
.pc-item-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
}
.pc-name {
  font-size: 13.5px;
  font-weight: 600;
  color: #134e4a;
}
.pc-score {
  flex-shrink: 0;
  font-size: 11.5px;
  color: #0f766e;
  font-weight: 600;
}
.pc-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  font-size: 12px;
  color: #4e5969;
  margin-top: 3px;
}
.pc-price {
  font-size: 13.5px;
  font-weight: 700;
  color: #c2410c;
  margin-top: 4px;
}
.pc-tags {
  margin-top: 6px;
}
.pc-tag-group {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 5px;
  margin-top: 4px;
}
.pc-tag-type {
  font-size: 11.5px;
  color: #0f766e;
  font-weight: 600;
}
.pc-tag {
  --el-tag-border-color: #a9ddcb;
  --el-tag-bg-color: #ffffff;
  --el-tag-text-color: #0f766e;
}
.pc-reason {
  margin: 6px 0 0;
  font-size: 12px;
  line-height: 1.6;
  color: #4e5969;
}
.pc-foot {
  margin-top: 6px;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.pc-detail, .pc-contact {
  display: inline-block;
  font-size: 12px;
  color: #0f766e;
  border: 1px solid #a9ddcb;
  background: #fff;
  border-radius: 6px;
  padding: 3px 10px;
  cursor: pointer;
  font-family: inherit;
}
.pc-detail:hover, .pc-contact:hover {
  background: #eaf8f2;
}
.pc-contact {
  color: #a35a25;
  border-color: #e8d0b4;
}
@media (max-width: 640px) {
  .pc-disclaimer { display: none; }
}
</style>
