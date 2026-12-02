// 二进制导出（Excel/Word 等）的共用小工具。
// 为什么不用 <a href> 直跳：导出接口要 Authorization: Bearer，直跳带不了 token，必然 401。
// 所以统一走 axios + responseType:'blob'，再 createObjectURL 触发下载。

/** 从 Content-Disposition 取文件名：优先 filename*=UTF-8''（urlencoded），回退 filename */
export function filenameFromDisposition(disposition, fallback) {
  if (!disposition) return fallback
  const star = /filename\*=UTF-8''([^;]+)/i.exec(disposition)
  if (star && star[1]) {
    try {
      return decodeURIComponent(star[1].trim().replace(/^"|"$/g, ''))
    } catch (e) {
      /* 解码失败就落到下面的普通 filename */
    }
  }
  const plain = /filename="?([^";]+)"?/i.exec(disposition)
  if (plain && plain[1]) return plain[1].trim()
  return fallback
}

/** blob → 隐藏 <a> 点击 → 释放 URL */
export function saveBlob(blob, filename) {
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = filename
  a.rel = 'noopener'
  a.style.display = 'none'
  document.body.appendChild(a)
  a.click()
  document.body.removeChild(a)
  setTimeout(() => URL.revokeObjectURL(url), 3000)
}

/**
 * 后端业务错误可能被包成 blob（HTTP 200 + {code:403,...}）。
 * 先嗅首字节再读文本：.xlsx/.docx 都是 ZIP（魔数 PK），不能把几 MB 二进制当字符串读。
 * 返回信封对象；不是 JSON 信封时返回 null。
 */
export async function envelopeFromBlob(blob) {
  if (!blob || typeof blob.size !== 'number' || !blob.size) return null
  try {
    const head = await blob.slice(0, 1).text()
    if (head !== '{' && head !== '[') return null
    const text = await blob.text()
    const body = JSON.parse(text)
    return body && typeof body === 'object' && Object.prototype.hasOwnProperty.call(body, 'code') ? body : null
  } catch (e) {
    return null
  }
}
