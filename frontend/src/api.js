const apiBaseUrl = String(import.meta.env.VITE_API_BASE_URL || '').replace(/\/+$/, '')
const localHost = ['localhost', '127.0.0.1'].includes(window.location.hostname)
const hostedWithTunnel = window.location.hostname === 'wangdada.site'

export const staticPreview = !apiBaseUrl && !localHost && !hostedWithTunnel

export function apiPath(path) {
  return `${apiBaseUrl}${path}`
}

export async function readError(response) {
  try {
    const body = await response.json()
    return body.message || body.detail?.message || body.detail || '请求失败，请重试'
  } catch { return '请求失败，请重试' }
}

export async function api(path, { method = 'GET', body, signal } = {}) {
  const options = { method, signal, headers: {} }
  if (body instanceof FormData) options.body = body
  else if (body !== undefined) {
    options.headers['Content-Type'] = 'application/json'
    options.body = JSON.stringify(body)
  }
  const response = await fetch(apiPath(path), options)
  if (!response.ok) throw new Error(await readError(response))
  if (response.status === 204) return null
  return response.json()
}

async function uploadChunked(file, onProgress) {
  const token = crypto.randomUUID().replaceAll('-', '')
  const chunkSize = 512 * 1024
  const totalChunks = Math.ceil(file.size / chunkSize)
  let next = 0
  let complete = 0
  async function worker() {
    while (next < totalChunks) {
      const index = next++
      const chunk = file.slice(index * chunkSize, Math.min((index + 1) * chunkSize, file.size))
      const bytes = new Uint8Array(await chunk.arrayBuffer())
      let binary = ''
      for (let offset = 0; offset < bytes.length; offset += 0x8000) {
        binary += String.fromCharCode(...bytes.subarray(offset, offset + 0x8000))
      }
      const response = await fetch(apiPath(`/api/v1/imports/upload/chunks/${token}/${index}`), {
        method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ contentBase64: btoa(binary) }),
      })
      if (!response.ok) throw new Error(await readError(response))
      complete++
      onProgress?.(Math.round(complete * 85 / totalChunks))
    }
  }
  await Promise.all(Array.from({ length: Math.min(6, totalChunks) }, () => worker()))
  const response = await fetch(apiPath(`/api/v1/imports/upload/chunks/${token}/complete`), {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ originalName: file.name, totalChunks }),
  })
  if (!response.ok) throw new Error(await readError(response))
  onProgress?.(100)
  return response.json()
}

export async function uploadAndInspect(file, onProgress) {
  if (!file) throw new Error('请选择文件')
  if (file.size > 2 * 1024 * 1024) return uploadChunked(file, onProgress)
  onProgress?.(15)
  const form = new FormData()
  form.append('file', file)
  const response = await fetch(apiPath('/api/v1/imports/upload'), { method: 'POST', body: form })
  if (!response.ok) throw new Error(await readError(response))
  onProgress?.(100)
  return response.json()
}

export async function downloadReport(report) {
  const response = await fetch(apiPath(`/api/v1/reports/${report.id}/download`))
  if (!response.ok) throw new Error(await readError(response))
  const blob = await response.blob()
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = report.fileName
  document.body.appendChild(link)
  link.click()
  link.remove()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}
