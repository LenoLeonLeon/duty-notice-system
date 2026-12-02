// AI 识别出的「联系人 / 联系方式」→ 备注（增补 v2 第 24.3 节）。
// 规则：两者都有 → `张三，13800138000`（中文逗号）；只有一个 → 只写那一个。
// 备注为空 → 直接写入；备注已有内容 → 换行追加，绝不覆盖用户已写的内容；
// 备注里已经包含该号码（或该整串）→ 不再重复追加。

function cleanContact(v) {
  return String(v == null ? '' : v)
    .trim()
    .replace(/^(联系人|联系电话|联系人电话)\s*[:：]?\s*/, '')
    .trim()
}

function cleanPhone(v) {
  return String(v == null ? '' : v).trim()
}

/**
 * @param {string} note 当前备注（原值）
 * @param {string} contact AI 返回的联系人姓名
 * @param {string} phone   AI 返回的联系方式
 * @returns {{ note: string, added: string|null, text: string }}
 *          note=写入后的备注；added=本次真正追加的那串（未写入为 null）；text=拼出来的联系串
 */
export function buildContactNote(note, contact, phone) {
  const c = cleanContact(contact)
  const p = cleanPhone(phone)
  const text = c && p ? `${c}，${p}` : c || p
  const cur = String(note == null ? '' : note)
  if (!text) return { note: cur, added: null, text: '' }

  // 已包含该号码（不管有没有联系人前缀）→ 视为已写过，不重复追加
  if (p && cur.includes(p)) return { note: cur, added: null, text }
  // 只有联系人、且备注里已有这个姓名 → 也不重复
  if (!p && cur.includes(c)) return { note: cur, added: null, text }
  if (cur.includes(text)) return { note: cur, added: null, text }

  if (!cur.trim()) return { note: text, added: text, text }
  // 已有内容：另起一行追加，保留原内容原样
  return { note: `${cur.replace(/[ \t]+$/, '')}\n${text}`, added: text, text }
}
