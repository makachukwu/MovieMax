const allowedHost = host => host === 'hakunaymatata.com' || host.endsWith('.hakunaymatata.com')
const providerHeaders = host => {
  if (host === 'bcdnxw.hakunaymatata.com' || host.endsWith('.bcdnxw.hakunaymatata.com')) return {
    Accept: '*/*',
    'Accept-Encoding': 'identity',
    'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/123.0.0.0 Safari/537.36',
    Origin: 'https://netfilm.world',
    Referer: 'https://netfilm.world/'
  }
  return { Accept: '*/*', 'Accept-Encoding': 'identity', 'User-Agent': 'okhttp/4.12.0' }
}

export default async function handler(req, res) {
  if (!['GET', 'HEAD'].includes(req.method || 'GET')) {
    res.setHeader('Allow', 'GET, HEAD')
    res.statusCode = 405
    return res.end('Method not allowed')
  }
  let current
  try { current = new URL(String(req.query.url || '')) } catch {
    res.statusCode = 400
    return res.end('A download URL is required')
  }
  if (current.protocol !== 'https:' || !allowedHost(current.hostname)) {
    res.statusCode = 403
    return res.end('Download host is not allowed')
  }

  // Preserve byte-range and validator headers so a browser download manager can
  // request the missing portion after a connection interruption.
  const range = req.headers.range
  const ifRange = req.headers['if-range']
  try {
    let upstream
    for (let hop = 0; hop <= 5; hop++) {
      const headers = providerHeaders(current.hostname)
      if (range) headers.Range = range
      if (ifRange) headers['If-Range'] = ifRange
      upstream = await fetch(current.href, { method: req.method, headers, redirect: 'manual' })
      if (![301, 302, 303, 307, 308].includes(upstream.status)) break
      const location = upstream.headers.get('location')
      if (!location || hop === 5) {
        res.statusCode = 502
        return res.end('Invalid or excessive download redirect')
      }
      current = new URL(location, current)
      if (current.protocol !== 'https:' || !allowedHost(current.hostname)) {
        res.statusCode = 403
        return res.end('Redirect host is not allowed')
      }
    }

    // Never silently return the complete file for a resume request: some
    // clients could otherwise append duplicate bytes to the partial download.
    if (range && upstream.status === 200) {
      await upstream.body?.cancel().catch(() => {})
      res.statusCode = 502
      res.setHeader('Accept-Ranges', 'none')
      return res.end('This provider does not support resumable downloads. Start a fresh download instead.')
    }

    res.statusCode = upstream.status
    for (const key of ['content-type', 'content-length', 'content-range', 'accept-ranges', 'cache-control', 'last-modified', 'etag', 'retry-after']) {
      const value = upstream.headers.get(key)
      if (value) res.setHeader(key, value)
    }
    const requestedName = String(req.query.filename || '')
    const fallbackName = current.pathname.split('/').pop() || 'MovieMax-download.mp4'
    const filename = (requestedName || fallbackName).replace(/[\/\r\n\0]/g, '_').replace(/[^a-zA-Z0-9._ ()-]/g, '_').trim().slice(0, 160) || 'MovieMax-download.mp4'
    if (req.method === 'GET' && (upstream.ok || upstream.status === 206)) {
      const encoded = encodeURIComponent(filename).replace(/['()*]/g, c => '%' + c.charCodeAt(0).toString(16).toUpperCase())
      res.setHeader('Content-Disposition', `attachment; filename="${filename.replace(/"/g, '_')}"; filename*=UTF-8''${encoded}`)
    }
    const contentType = (upstream.headers.get('content-type') || '').toLowerCase()
    if (req.method === 'GET' && upstream.ok && /^(text\/html|application\/json|text\/plain)/.test(contentType)) {
      await upstream.body?.cancel().catch(() => {})
      res.statusCode = 502
      return res.end('The provider returned a web page or metadata instead of a video file')
    }
    res.setHeader('Access-Control-Allow-Origin', '*')
    res.setHeader('X-Content-Type-Options', 'nosniff')
    if (req.method === 'HEAD' || !upstream.body) return res.end()

    const reader = upstream.body.getReader()
    let clientClosed = false
    res.on('close', () => {
      clientClosed = true
      reader.cancel().catch(() => {})
    })
    while (!clientClosed) {
      const { done, value } = await reader.read()
      if (done) break
      if (!res.write(Buffer.from(value))) {
        await new Promise(resolve => res.once('drain', resolve))
      }
    }
    if (!clientClosed) res.end()
  } catch (error) {
    if (!res.headersSent) {
      res.statusCode = 502
      res.setHeader('Content-Type', 'text/plain')
    }
    if (!res.destroyed) res.end(error instanceof Error ? error.message : 'Download delivery failed')
  }
}
