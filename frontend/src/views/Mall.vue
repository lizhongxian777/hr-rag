<template>
  <div class="mall-page">
    <header class="topbar">
      <div class="brand" @click="router.push('/')">
        <div class="brand-logo">家</div>
        <div>
          <div class="brand-name">装修好物推荐</div>
          <div class="brand-sub">家装国标 RAG 助手 · 业主商城</div>
        </div>
      </div>
      <nav class="nav">
        <button type="button" class="nav-item" @click="router.push('/')">智能问答</button>
        <button type="button" class="nav-item" @click="router.push('/hall')">问答大厅</button>
        <button type="button" class="nav-item" @click="router.push('/favorites')">我的收藏</button>
        <button type="button" class="nav-item" @click="router.push('/house')">我的房屋</button>
        <button type="button" class="nav-item" @click="router.push('/messages')">我的私信</button>
        <button type="button" class="nav-item active">装修好物</button>
      </nav>
      <UserMenu />
    </header>

    <main class="body">
      <div class="page-head">
        <h1>装修好物推荐</h1>
        <p class="sub">两个区域互不混淆：平台商品直达购物平台，入驻商家商品可外跳或查看站内详情</p>
      </div>

      <el-alert type="warning" show-icon :closable="false" class="disclaimer">
        <template #title>
          商品信息由商家或第三方平台提供，不属于国家标准条文，不构成国标符合性背书
        </template>
      </el-alert>

      <!-- ==================== 区域一：平台商品区 ==================== -->
      <section class="zone platform-zone">
        <div class="zone-head">
          <div>
            <h2><span class="zone-no">01</span> 平台商品区</h2>
            <p>按关键词搜索淘宝、天猫、京东等主流购物平台的商品，点击「查看详情」直达对应平台商品页面</p>
          </div>
          <el-tag type="primary" effect="plain" size="small">第三方平台 · 仅外跳</el-tag>
        </div>

        <div class="platform-filter">
          <el-input v-model="platformQuery.keyword" placeholder="搜索平台商品，如：防水涂料 / 防滑地砖 / 花洒"
                    clearable :prefix-icon="Search" style="max-width: 340px"
                    @keyup.enter="loadPlatformProducts" @clear="loadPlatformProducts" />
          <el-select v-model="platformQuery.platform" placeholder="全部平台" clearable style="width: 140px">
            <el-option v-for="p in platformOptions" :key="p" :label="p" :value="p" />
          </el-select>
          <el-button type="primary" :icon="Search" @click="loadPlatformProducts">搜索平台商品</el-button>
          <el-checkbox v-model="platformQuery.online" label="联网搜同款" />
          <span class="result-count">共 {{ platformList.length }} 件</span>
        </div>
        <p class="zone-tip">
          每条平台商品都带有对应平台的商品页链接，不会进入站内详情；勾选「联网搜同款」会额外检索该平台的公开商品页。
        </p>

        <div v-loading="platformLoading" class="products">
          <el-empty v-if="!platformLoading && !platformList.length"
                    description="没有匹配的平台商品，试试更换关键词或平台" :image-size="80" />
          <div v-else class="grid">
            <article v-for="(p, i) in platformList" :key="(p.id ?? 'net') + '-' + i" class="product-card platform-card">
              <div class="card-img">
                <img :src="resolveImage(p, 'platform')" :alt="p.title"
                     @error="onImageError($event, p.platform)" />
                <span class="platform-badge">{{ p.platform }}</span>
                <span v-if="p.source === 'NETWORK'" class="network-badge">联网结果</span>
              </div>
              <div class="card-body">
                <h3 class="pc-title">{{ p.title }}</h3>
                <div class="pc-meta">{{ p.category || '商品' }}<span v-if="p.spec"> · {{ p.spec }}</span></div>
                <div class="pc-price">{{ fmtPrice(p.priceMin, p.priceMax) }}</div>
                <p v-if="p.description" class="pc-desc">{{ p.description }}</p>
                <div class="pc-foot">
                  <el-button type="primary" size="small" @click="openPlatform(p)">
                    {{ detailButtonText(p) }}
                  </el-button>
                  <span class="link-hint">跳转至 {{ p.platform }} 商品页面</span>
                </div>
              </div>
            </article>
          </div>
        </div>
      </section>

      <!-- ==================== 区域二：入驻商家商品区 ==================== -->
      <section class="zone merchant-zone">
        <div class="zone-head">
          <div>
            <h2><span class="zone-no">02</span> 入驻商家商品区</h2>
            <p>商家自主录入并维护商品；配置了跳转 URL 时外跳，未配置时展示统一的站内商品详情</p>
          </div>
          <el-button size="small" :icon="ChatDotRound" @click="router.push('/messages')">我的私信</el-button>
        </div>

        <!-- 商家卡片：直接发起一对一会话 -->
        <div v-loading="merchantLoading" class="merchant-strip">
          <el-empty v-if="!merchantLoading && !merchants.length" description="暂无已入驻商家" :image-size="60" />
          <div v-for="m in merchants" :key="m.id" class="merchant-card"
               :class="{ active: query.merchantId === m.id }" @click="toggleMerchant(m)">
            <div class="mc-avatar">商</div>
            <div class="mc-info">
              <h4>{{ m.name }}</h4>
              <div class="mc-line">主营：{{ m.category || '家装建材' }} · 已录入 {{ m.productCount }} 件商品</div>
              <p class="mc-intro">{{ m.intro || '平台认证入驻商家' }}</p>
            </div>
            <div class="mc-actions">
              <el-button size="small" type="primary" plain @click.stop="contactMerchant(m, null)">联系商家</el-button>
              <el-button size="small" text @click.stop="toggleMerchant(m)">
                {{ query.merchantId === m.id ? '查看全部' : '只看该商家' }}
              </el-button>
            </div>
          </div>
        </div>

        <!-- 五维筛选 + 关键词 + 房屋预筛（本区独立，不影响平台商品区） -->
        <section class="filter-panel">
          <div class="filter-grid">
            <div v-for="f in filterDefs" :key="f.key" class="filter-item">
              <label class="filter-label">{{ f.label }}</label>
              <el-select v-model="query[f.key]" :placeholder="'全部' + f.label" clearable
                         style="width: 100%" @change="reload">
                <el-option v-for="opt in options[f.options]" :key="opt" :label="opt" :value="opt" />
              </el-select>
            </div>
            <div class="filter-item">
              <label class="filter-label">关键词</label>
              <el-input v-model="query.keyword" placeholder="搜索商品名称 / 简介" clearable
                        :prefix-icon="Search" @keyup.enter="reload" @clear="reload" />
            </div>
          </div>
          <div class="filter-actions">
            <el-button type="primary" :icon="Search" @click="reload">搜索</el-button>
            <el-button :icon="RefreshLeft" @click="resetFilters">重置</el-button>
            <el-button type="success" plain :icon="House" :loading="prefilling" @click="prefillByHouse">
              按我的房屋预筛
            </el-button>
            <span class="result-count">共 {{ total }} 件商品</span>
          </div>
        </section>

        <p class="zone-tip">
          与商家工作台读取同一份商品数据，商家修改名称、介绍、基础信息或跳转 URL 后刷新即可同步；
          状态徽标说明商品是否仍在平台审核 / 推荐流中展示，不影响查看详情与联系商家。
        </p>

        <div v-loading="loading" class="products">
          <el-empty v-if="!loading && !list.length" description="没有符合条件的商家商品，试试放宽筛选条件" />
          <div v-else class="grid">
            <article v-for="(p, i) in list" :key="p.id ?? i" class="product-card merchant-card">
              <div class="card-img">
                <img :src="resolveImage(p, 'merchant')" :alt="p.title"
                     @error="onImageError($event, p.category)" />
                <span class="mode-badge" :class="{ internal: p.detailMode === 'INTERNAL' }">
                  {{ p.detailMode === 'EXTERNAL' ? '商家指定外链' : '站内详情' }}
                </span>
              </div>
              <div class="card-body">
                <div class="pc-top">
                  <span class="pc-category">{{ p.category || '商品' }}</span>
                  <el-tag size="small" :type="auditLabel(p.auditStatus).type" effect="plain">
                    {{ auditLabel(p.auditStatus).text }}
                  </el-tag>
                </div>
                <h3 class="pc-title">{{ p.title }}</h3>
                <div class="pc-merchant">商家：{{ p.merchantName || '—' }}<span v-if="p.spec"> · {{ p.spec }}</span></div>
                <div class="pc-price">{{ fmtPrice(p.priceMin, p.priceMax) }}</div>

                <div v-if="groupedTags(p.tags).length" class="pc-tags">
                  <div v-for="g in groupedTags(p.tags)" :key="g.label" class="tag-group">
                    <span class="tag-type">{{ g.label }}</span>
                    <el-tag v-for="(v, vi) in g.values" :key="vi" size="small" effect="plain" class="tag">{{ v }}</el-tag>
                  </div>
                </div>

                <p v-if="p.description" class="pc-desc">{{ p.description }}</p>

                <div class="pc-foot">
                  <el-button type="primary" size="small" @click="openMerchantProduct(p, i)">
                    {{ detailButtonText(p) }}
                  </el-button>
                  <el-button size="small" text @click="router.push(`/mall/product/${p.id}`)">站内资料</el-button>
                  <el-button size="small" text :icon="ChatDotRound"
                             @click="contactMerchant({ id: p.merchantId, name: p.merchantName }, p)">
                    联系商家
                  </el-button>
                </div>
              </div>
            </article>
          </div>
        </div>

        <div v-if="total > size" class="pager">
          <el-pagination background layout="total, prev, pager, next" :total="total"
                         :page-size="size" :current-page="current" @current-change="onPage" />
        </div>
      </section>
    </main>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { ChatDotRound, House, RefreshLeft, Search } from '@element-plus/icons-vue'
import UserMenu from '@/components/UserMenu.vue'
import {
  mallFilters, mallMerchants, mallMerchantProducts, mallPlatformProducts, mallPlatforms,
  myHouses, trackProductClick, dmStart
} from '@/api'
import {
  auditLabel, detailButtonText, fmtPrice, groupedTags, onImageError, openProduct,
  placeholderImage, resolveImage
} from '@/utils/product'

const router = useRouter()

/** filters 接口暂时为空 / 失败时的兜底常量，保证页面可直接用于演示截图 */
const FALLBACK = {
  scenes: ['厨房', '卫生间', '客厅', '卧室', '阳台', '全屋'],
  categories: ['瓷砖', '地板', '卫浴', '橱柜', '涂料', '门窗', '灯具', '五金'],
  budgets: ['5万以下', '5-15万', '15-30万', '30万以上'],
  layouts: ['小户型', '一室一厅', '两室一厅', '三室两厅', '四室及以上'],
  styles: ['现代简约', '北欧', '新中式', '轻奢', '日式', '美式']
}
const filterDefs = [
  { key: 'scene', label: '场景', options: 'scenes' },
  { key: 'category', label: '品类', options: 'categories' },
  { key: 'budget', label: '预算档', options: 'budgets' },
  { key: 'layout', label: '户型', options: 'layouts' },
  { key: 'style', label: '风格', options: 'styles' }
]

/* ---------------- 区域一：平台商品 ---------------- */
const platformOptions = ref(['淘宝', '天猫', '京东', '拼多多', '苏宁'])
const platformQuery = reactive({ keyword: '', platform: '', online: false })
const platformList = ref([])
const platformLoading = ref(false)

async function loadPlatformOptions() {
  try {
    const list = await mallPlatforms()
    if (Array.isArray(list) && list.length) platformOptions.value = list
  } catch (e) { /* 保留兜底列表 */ }
}

async function loadPlatformProducts() {
  platformLoading.value = true
  try {
    platformList.value = (await mallPlatformProducts({
      keyword: platformQuery.keyword || undefined,
      platform: platformQuery.platform || undefined,
      online: platformQuery.online
    })) || []
  } catch (e) {
    platformList.value = []
  } finally {
    platformLoading.value = false
  }
}

/** 平台商品一律外跳；不写商家商品点击埋点，避免两类数据混淆 */
function openPlatform(p) {
  const result = openProduct(p, null, ElMessage)
  if (result === 'INTERNAL') ElMessage.warning('平台商品不应进入站内详情，请检查数据')
}

/* ---------------- 区域二：入驻商家商品 ---------------- */
const filters = ref({})
const query = reactive({
  scene: '', category: '', budget: '', layout: '', style: '', keyword: '', merchantId: ''
})
const list = ref([])
const total = ref(0)
const current = ref(1)
const size = 12
const loading = ref(false)
const prefilling = ref(false)
const merchants = ref([])
const merchantLoading = ref(false)

function withFallback(arr, fb) {
  return Array.isArray(arr) && arr.length ? arr : fb
}
const options = computed(() => ({
  scenes: withFallback(filters.value.scenes, FALLBACK.scenes),
  categories: withFallback(filters.value.categories, FALLBACK.categories),
  budgets: withFallback(filters.value.budgets, FALLBACK.budgets),
  layouts: withFallback(filters.value.layouts, FALLBACK.layouts),
  styles: withFallback(filters.value.styles, FALLBACK.styles)
}))

function buildParams() {
  const p = { page: current.value, size }
  for (const key of ['scene', 'category', 'budget', 'layout', 'style', 'keyword', 'merchantId']) {
    if (query[key]) p[key] = query[key]
  }
  return p
}

async function loadMerchantProducts() {
  loading.value = true
  try {
    const res = await mallMerchantProducts(buildParams())
    list.value = res.records || []
    total.value = Number(res.total) || 0
  } catch (e) {
    list.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
}

async function loadMerchants() {
  merchantLoading.value = true
  try {
    merchants.value = (await mallMerchants()) || []
  } catch (e) {
    merchants.value = []
  } finally {
    merchantLoading.value = false
  }
}

async function loadFilters() {
  try {
    filters.value = (await mallFilters()) || {}
  } catch (e) {
    filters.value = {}
  }
}

function reload() {
  current.value = 1
  loadMerchantProducts()
}

function onPage(page) {
  current.value = page
  loadMerchantProducts()
  window.scrollTo({ top: 0, behavior: 'smooth' })
}

function resetFilters() {
  for (const key of Object.keys(query)) query[key] = ''
  reload()
}

function toggleMerchant(m) {
  query.merchantId = query.merchantId === m.id ? '' : m.id
  reload()
}

/** 商家商品：外链 / 站内详情由统一工具分流，点击埋点只作用于 product 表的商家商品 */
function openMerchantProduct(p, i) {
  const mode = openProduct(p, router, ElMessage)
  if (mode === 'EXTERNAL' || mode === 'INTERNAL') {
    trackProductClick({
      productId: p.id,
      messageId: null,
      source: 'MALL',
      scene: query.scene || '',
      position: i + 1
    }).catch(() => {})
  }
}

/** 发起 / 复用一对一会话后带着会话 ID 进入私信页；商家端即时可见 */
async function contactMerchant(m, product) {
  if (!m?.id) return
  const content = product
    ? `您好，我想咨询「${product.title}」的价格与适用性。`
    : `您好，想咨询一下「${m.name || '贵店'}」的商品。`
  try {
    const conv = await dmStart({
      merchantId: m.id,
      productId: product?.id || null,
      content
    })
    ElMessage.success('已发起会话')
    router.push({ path: '/messages', query: { c: conv.id } })
  } catch (e) {
    ElMessage.error(e.message || '发起会话失败')
  }
}

/** 预算（万元）→ 预算档序号：≤5 / 5–15 / 15–30 / ≥30 */
function budgetIndex(wan) {
  const n = Number(wan)
  if (!Number.isFinite(n) || n <= 5) return 0
  if (n <= 15) return 1
  if (n <= 30) return 2
  return 3
}

/** 按「我的房屋」档案预填筛选项 */
async function prefillByHouse() {
  prefilling.value = true
  try {
    const houses = (await myHouses()) || []
    const house = houses.find((h) => h.isDefault) || houses[0]
    if (!house) {
      ElMessage.info('尚未登记房屋档案，请先到「我的房屋」添加')
      return
    }
    const budgets = options.value.budgets
    if (house.budgetWan != null && budgets.length) {
      query.budget = budgets[Math.min(budgetIndex(house.budgetWan), budgets.length - 1)]
    }
    const layouts = options.value.layouts
    const area = Number(house.area)
    if (area > 0 && area < 90) {
      const small = layouts.find((x) => String(x).includes('小户型'))
      if (small) query.layout = small
    } else if (house.layout) {
      const matched = layouts.find((x) =>
        String(x) === house.layout ||
        String(house.layout).includes(String(x)) ||
        String(x).includes(String(house.layout)))
      if (matched) query.layout = matched
    }
    ElMessage.success('已按您的房屋档案预筛，可继续手动调整')
    reload()
  } catch (e) {
    ElMessage.warning('读取房屋档案失败，请稍后重试')
  } finally {
    prefilling.value = false
  }
}

onMounted(async () => {
  await Promise.all([loadFilters(), loadMerchants(), loadPlatformOptions()])
  await Promise.all([loadPlatformProducts(), loadMerchantProducts()])
})
</script>

<style scoped>
.mall-page { min-height: 100vh; background: var(--bg, #f7f6f4); }

.topbar {
  display: flex; align-items: center; justify-content: space-between; gap: 16px;
  padding: 12px 24px; background: #fff; border-bottom: 1px solid var(--line);
  position: sticky; top: 0; z-index: 10;
}
.brand { display: flex; align-items: center; gap: 10px; cursor: pointer; }
.brand-logo {
  width: 36px; height: 36px; border-radius: 10px; background: var(--brand); color: #fff;
  display: flex; align-items: center; justify-content: center; font-weight: 700; font-size: 17px;
}
.brand-name { font-size: 15px; font-weight: 700; color: var(--ink); }
.brand-sub { font-size: 11.5px; color: var(--ink-3); }
.nav { display: flex; gap: 4px; margin-left: 20px; flex: 1; }
.nav-item {
  border: none; background: transparent; padding: 7px 12px; border-radius: 8px;
  font-size: 13.5px; color: var(--ink-2); cursor: pointer;
}
.nav-item:hover { background: var(--brand-light); color: var(--brand-dark); }
.nav-item.active { background: var(--brand-light); color: var(--brand-dark); font-weight: 600; }

.body { max-width: 1180px; margin: 0 auto; padding: 22px 24px 48px; }
.page-head h1 { margin: 0 0 4px; font-size: 22px; color: var(--ink); }
.page-head .sub { margin: 0 0 16px; font-size: 13px; color: var(--ink-3); }
.disclaimer { margin-bottom: 18px; }

.zone {
  background: #fff; border: 1px solid var(--line); border-radius: var(--radius);
  padding: 18px; margin-bottom: 22px;
}
.platform-zone { border-top: 3px solid #4a86a8; }
.merchant-zone { border-top: 3px solid #2f8f78; }
.zone-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 12px; margin-bottom: 14px; }
.zone-head h2 { margin: 0 0 5px; font-size: 17px; color: var(--ink); }
.zone-head p { margin: 0; font-size: 12.5px; color: var(--ink-3); line-height: 1.6; }
.zone-no {
  display: inline-block; margin-right: 8px; padding: 1px 7px; border-radius: 5px;
  font-size: 12px; color: #fff; background: #4a86a8;
}
.merchant-zone .zone-no { background: #2f8f78; }
.zone-tip { margin: 10px 0 0; font-size: 11.5px; color: var(--ink-3); line-height: 1.6; }

.platform-filter { display: flex; align-items: center; flex-wrap: wrap; gap: 10px; }
.result-count { margin-left: auto; font-size: 12.5px; color: var(--ink-3); }

.merchant-strip { display: grid; grid-template-columns: repeat(auto-fill, minmax(320px, 1fr)); gap: 12px; margin-bottom: 16px; }
.merchant-card {
  display: flex; align-items: center; gap: 12px; padding: 12px;
  border: 1px solid #d8ebe4; border-radius: 10px; background: #f7fcfa; cursor: pointer;
  transition: all 0.15s;
}
.merchant-card:hover { border-color: #2f8f78; box-shadow: var(--shadow); }
.merchant-card.active { border-color: #2f8f78; background: #eaf7f2; }
.mc-avatar {
  width: 40px; height: 40px; flex-shrink: 0; border-radius: 10px; background: #2f8f78;
  color: #fff; font-weight: 700; display: flex; align-items: center; justify-content: center;
}
.mc-info { flex: 1; min-width: 0; }
.mc-info h4 { margin: 0 0 3px; font-size: 13.5px; color: var(--ink); }
.mc-line { font-size: 11.5px; color: var(--ink-2); }
.mc-intro {
  margin: 3px 0 0; font-size: 11.5px; color: var(--ink-3); line-height: 1.5;
  display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden;
}
.mc-actions { display: flex; flex-direction: column; gap: 4px; flex-shrink: 0; }

.filter-panel {
  background: #fafafa; border: 1px solid var(--line); border-radius: var(--radius);
  padding: 16px 18px; margin-bottom: 6px;
}
.filter-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px 16px; }
.filter-item { display: flex; flex-direction: column; gap: 5px; }
.filter-label { font-size: 12px; color: var(--ink-2); }
.filter-actions { display: flex; align-items: center; flex-wrap: wrap; gap: 10px; margin-top: 14px; }

.products { min-height: 140px; margin-top: 14px; }
.grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(270px, 1fr)); gap: 16px; }
.product-card {
  background: #fff; border: 1px solid var(--line); border-radius: var(--radius);
  display: flex; flex-direction: column; overflow: hidden; transition: all 0.15s;
}
.product-card:hover { border-color: #e2cdb6; box-shadow: var(--shadow); transform: translateY(-2px); }
.platform-card { border-color: #d6e6f0; }
.card-img { position: relative; height: 140px; background: #f3f1ee; }
.card-img img { width: 100%; height: 100%; object-fit: cover; display: block; }
.platform-badge, .mode-badge, .network-badge {
  position: absolute; top: 8px; left: 8px; font-size: 11px; font-weight: 600;
  color: #fff; background: #4a86a8; border-radius: 5px; padding: 2px 8px;
}
.mode-badge { background: #c2703a; }
.mode-badge.internal { background: #2f8f78; }
.network-badge { left: auto; right: 8px; background: #6b7280; }
.card-body { padding: 13px 15px 15px; display: flex; flex-direction: column; flex: 1; }

.pc-top { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.pc-category {
  font-size: 11.5px; color: var(--brand-dark); background: var(--brand-light);
  border-radius: 5px; padding: 1px 8px;
}
.pc-title { margin: 8px 0 6px; font-size: 15px; line-height: 1.5; color: var(--ink); }
.pc-meta, .pc-merchant { font-size: 12px; color: var(--ink-3); line-height: 1.6; }
.pc-price { margin: 8px 0; font-size: 16px; font-weight: 700; color: #c2410c; }
.pc-tags { margin: 4px 0; }
.tag-group { display: flex; align-items: center; flex-wrap: wrap; gap: 5px; margin-top: 5px; }
.tag-type { font-size: 11.5px; color: var(--brand-dark); font-weight: 600; }
.tag { --el-tag-border-color: #ecd9c2; --el-tag-bg-color: #fdf8f2; --el-tag-text-color: var(--brand-dark); }
.pc-desc {
  margin: 10px 0 0; font-size: 12.5px; line-height: 1.7; color: var(--ink-2);
  display: -webkit-box; -webkit-line-clamp: 3; -webkit-box-orient: vertical; overflow: hidden;
}
.pc-foot {
  margin-top: auto; padding-top: 10px; border-top: 1px dashed var(--line);
  display: flex; align-items: center; flex-wrap: wrap; gap: 6px;
}
.link-hint { font-size: 11px; color: var(--ink-3); }
.pager { display: flex; justify-content: center; padding: 20px 0 0; }

@media (max-width: 900px) {
  .filter-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .nav { display: none; }
}
@media (max-width: 560px) {
  .filter-grid { grid-template-columns: 1fr; }
  .body { padding: 14px 14px 40px; }
  .topbar { padding: 10px 14px; }
  .zone { padding: 14px; }
}
</style>
