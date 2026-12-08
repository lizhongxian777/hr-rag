/**
 * V2.9 商城公共工具：两类商品的跳转分流、价格/匹配度格式化、图片占位。
 *
 * 设计红线（需求方明确要求「两类商品的跳转逻辑互不混淆」）：
 *  1. 平台商品（带 platform / source=CATALOG|NETWORK）→ 一律外跳对应平台商品页，
 *     即使缺链接也不允许落到站内详情终点；
 *  2. 入驻商家商品（product 表）→ 有合规 http(s) 外链则外跳，
 *     未配置外链或 detailMode=INTERNAL 则统一进入站内终点 /mall/product/:id。
 * 所有页面（商城、问答商品卡片、站内详情）都必须调用这里的 openProduct / productLink。
 */

export function safeUrl(url) {
  if (!url || typeof url !== 'string') return null
  const v = url.trim()
  return /^https?:\/\//i.test(v) ? v : null
}

export function isPlatformProduct(p) {
  return !!p && (!!p.platform || ['PLATFORM', 'CATALOG', 'NETWORK'].includes(p.source))
}

/** 返回应外跳的 URL；返回 null 表示走站内详情（平台商品除外，见 openProduct） */
export function productLink(p) {
  if (!p) return null
  if (isPlatformProduct(p)) return safeUrl(p.detailUrl)
  if (p.detailMode === 'INTERNAL') return null
  if (p.detailMode === 'EXTERNAL') return safeUrl(p.detailUrl)
  return safeUrl(p.detailUrl)
}

/**
 * 统一「查看详情」入口。
 * @returns {'EXTERNAL'|'INTERNAL'|'BLOCKED'} BLOCKED 表示平台商品缺链接，已提示用户
 */
export function openProduct(p, router, ElMessage) {
  const link = productLink(p)
  if (isPlatformProduct(p)) {
    if (!link) {
      ElMessage?.warning?.('该平台商品暂未提供可用链接，请换一个商品或稍后重试')
      return 'BLOCKED'
    }
    window.open(link, '_blank', 'noopener,noreferrer')
    return 'EXTERNAL'
  }
  if (link) {
    window.open(link, '_blank', 'noopener,noreferrer')
    return 'EXTERNAL'
  }
  if (p?.id != null && router) {
    router.push(`/mall/product/${p.id}`)
    return 'INTERNAL'
  }
  return 'BLOCKED'
}

/** 商家商品「查看详情」按钮文案：让用户在点击前就知道会去哪里 */
export function detailButtonText(p) {
  if (isPlatformProduct(p)) return `前往${p.platform || '平台'}查看 ↗`
  return productLink(p) ? '查看详情 ↗' : '查看站内详情'
}

export function fmtPrice(min, max) {
  const a = Number(min), b = Number(max)
  const lo = Number.isFinite(a) && min != null && min !== '' ? a : null
  const hi = Number.isFinite(b) && max != null && max !== '' ? b : null
  const yuan = (n) => '¥' + Number(n).toLocaleString('zh-CN', { maximumFractionDigits: 2 })
  if (lo != null && hi != null) return lo === hi ? yuan(lo) : `${yuan(lo)} ~ ${yuan(hi)}`
  if (lo != null) return `${yuan(lo)} 起`
  if (hi != null) return `${yuan(hi)} 以内`
  return '价格面议'
}

export function fmtScore(v) {
  const n = Number(v)
  return Number.isFinite(n) ? n.toFixed(3) : (0).toFixed(3)
}

const TAG_TYPE_LABELS = {
  SCENE: '场景', CATEGORY: '品类', BUDGET: '预算', LAYOUT: '户型', STYLE: '风格',
  BRAND: '品牌', MATERIAL: '材质', FEATURE: '特点', CERT: '认证', CERTIFICATION: '认证',
  PROMOTION: '促销', COLOR: '颜色', SIZE: '尺寸', SERIES: '系列', FUNCTION: '功能'
}

export function groupedTags(tags) {
  const map = new Map()
  for (const t of tags || []) {
    if (!t || t.tagValue == null || t.tagValue === '') continue
    const key = t.tagType || '其他'
    if (!map.has(key)) map.set(key, [])
    map.get(key).push(t.tagValue)
  }
  return Array.from(map, ([type, values]) => ({ label: TAG_TYPE_LABELS[type] || type || '标签', values }))
}

export const AUDIT_LABELS = {
  DRAFT: { text: '草稿 · 待重新审核', type: 'info' },
  PENDING: { text: '待平台审核', type: 'warning' },
  APPROVED: { text: '审核通过', type: 'success' },
  REJECTED: { text: '审核驳回', type: 'danger' }
}

export function auditLabel(status) {
  return AUDIT_LABELS[status] || { text: status || '未知', type: 'info' }
}

/**
 * V2.9.2 统一商品主图解析。
 *
 * 历史演示数据里的 picsum.photos 外链在网络不通时会「长时间挂起」而不触发 img.error，
 * 结果是卡片一直空白（用户在商家端看到的就是这个）。这里在渲染前就把失效外链
 * 直接换成 frontend/public/products 下的本地 SVG，根本不发起外网请求。
 *
 * @param {object} p   商品对象
 * @param {'merchant'|'platform'} kind 商品来源，决定使用 product-N / platform-N 图
 */
export function resolveImage(p, kind = 'merchant') {
  const raw = p?.imageUrl
  if (raw && /^\/products\//.test(raw)) return raw
  if (raw && /^https?:\/\//i.test(raw) && !/picsum\.photos/i.test(raw)) return raw
  // 联网搜同款结果没有本地示意图，直接用内联占位，避免请求不存在的静态文件
  if (p?.source === 'NETWORK') return placeholderImage(p?.platform || '商品')
  const id = Number(p?.id)
  // 本地示意图只覆盖演示商品（平台 12 件 / 商家 6 件）；商家后录的商品直接用内联占位
  const max = kind === 'platform' ? 12 : 6
  if (Number.isInteger(id) && id >= 1 && id <= max) {
    return kind === 'platform'
      ? `/products/platform-${id}.svg`
      : `/products/product-${id}.svg`
  }
  return placeholderImage(p?.category || p?.platform || '商品')
}

/** 商品主图加载失败时的内联占位图（不依赖外网） */
export function placeholderImage(label = '商品') {
  const text = String(label || '商品').slice(0, 4)
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="480" height="320" viewBox="0 0 480 320">
    <defs><linearGradient id="g" x1="0" y1="0" x2="1" y2="1">
      <stop offset="0%" stop-color="#f3ece3"/><stop offset="100%" stop-color="#e4eef1"/>
    </linearGradient></defs>
    <rect width="480" height="320" fill="url(#g)"/>
    <circle cx="240" cy="132" r="48" fill="none" stroke="#c9b7a3" stroke-width="3"/>
    <path d="M205 165l35-38 28 30 22-20 30 32z" fill="#cbb9a5" opacity="0.75"/>
    <text x="240" y="238" text-anchor="middle" font-size="22" fill="#8a735d" font-family="sans-serif">${text}</text>
    <text x="240" y="268" text-anchor="middle" font-size="14" fill="#a89884" font-family="sans-serif">暂无商品主图</text>
  </svg>`
  return 'data:image/svg+xml;charset=UTF-8,' + encodeURIComponent(svg)
}

export function onImageError(event, label) {
  const img = event?.target
  if (img && !img.dataset.fallbackApplied) {
    img.dataset.fallbackApplied = '1'
    img.src = placeholderImage(label)
  }
}
