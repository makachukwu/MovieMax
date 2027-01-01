export default async function handler(req, res) {
  if (req.method !== 'GET') {
    res.setHeader('Allow', 'GET')
    return res.status(405).json({ error: 'Method not allowed' })
  }

  const token = process.env.TMDB_READ_ACCESS_TOKEN
  if (!token) return res.status(503).json({ error: 'Movie catalogue is not configured yet.' })

  try {
    const incoming = new URL(req.url || '/', 'https://moviemax.local')
    const route = incoming.searchParams.get('path') || ''
    if (!/^(trending|search|movie|tv)(\/|$)/.test(route)) {
      return res.status(400).json({ error: 'Unsupported TMDB endpoint.' })
    }

    const query = new URLSearchParams(incoming.searchParams)
    query.delete('path')
    const suffix = query.toString() ? `?${query.toString()}` : ''
    const upstream = await fetch(`https://api.themoviedb.org/3/${route}${suffix}`, {
      headers: { Authorization: `Bearer ${token}`, accept: 'application/json' }
    })
    const body = await upstream.text()
    res.setHeader('Content-Type', 'application/json; charset=utf-8')
    if (upstream.ok) res.setHeader('Cache-Control', 'public, s-maxage=300, stale-while-revalidate=600')
    return res.status(upstream.status).send(body)
  } catch {
    return res.status(502).json({ error: 'Could not reach the movie catalogue. Please try again.' })
  }
}
