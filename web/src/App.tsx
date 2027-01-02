import { useEffect, useMemo, useRef, useState } from 'react'
import { Bookmark, Check, Download, Film, Search, Settings2, Star, X, Captions, LoaderCircle, Clapperboard } from 'lucide-react'

type Movie = {
  id: number
  title?: string
  name?: string
  overview?: string
  poster_path: string | null
  backdrop_path: string | null
  vote_average: number
  release_date?: string
  first_air_date?: string
  media_type?: string
}
type Feed = { results: Movie[] }
type Caption = { url: string; language?: string; display?: string; fileName?: string }
type Source = { provider: string; format: string; url: string; downloadUrl?: string | null; resolution?: string; size?: number; captions?: Caption[] }

const image = (path: string | null, size = 'w500') => path ? `https://image.tmdb.org/t/p/${size}${path}` : ''
const titleOf = (movie: Movie) => movie.title || movie.name || 'Untitled'
const yearOf = (movie: Movie) => (movie.release_date || movie.first_air_date || '').slice(0, 4)
const isTv = (movie: Movie, tab: string) => movie.media_type === 'tv' || tab === 'tv'
const formatSize = (bytes?: number) => {
  if (!bytes || bytes <= 0) return ''
  const gb = bytes / (1024 ** 3)
  return gb >= 1 ? `${gb.toFixed(2)} GB` : `${Math.max(1, Math.round(bytes / (1024 ** 2)))} MB`
}
const directDownload = (source: Source) => source.downloadUrl || (source.format.toLowerCase().includes('mp4') ? source.url : '')
const downloadHref = (raw: string, filename: string) => {
  try {
    const url = new URL(raw)
    if (url.protocol === 'https:' && (url.hostname === 'hakunaymatata.com' || url.hostname.endsWith('.hakunaymatata.com'))) return '/api/download-file?url=' + encodeURIComponent(raw) + '&filename=' + encodeURIComponent(filename)
  } catch {}
  return raw
}

export default function App() {
  const [settings, setSettings] = useState(false)
  const [query, setQuery] = useState('')
  const [activeTab, setActiveTab] = useState<'movies' | 'tv' | 'saved'>('movies')
  const [items, setItems] = useState<Movie[]>([])
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')
  const [selected, setSelected] = useState<Movie | null>(null)
  const [sources, setSources] = useState<Source[]>([])
  const [sourceLoading, setSourceLoading] = useState(false)
  const [sourceError, setSourceError] = useState('')
  const [season, setSeason] = useState(1)
  const [episode, setEpisode] = useState(1)
  const searchCache = useRef(new Map<string, Movie[]>())
  const [saved, setSaved] = useState<Movie[]>(() => {
    try { return JSON.parse(localStorage.getItem('moviemax_saved') || '[]') as Movie[] } catch { return [] }
  })

  const endpoint = useMemo(() => activeTab === 'tv' ? 'tv' : 'movie', [activeTab])

  useEffect(() => {
    localStorage.setItem('moviemax_saved', JSON.stringify(saved))
  }, [saved])

  useEffect(() => {
    if (activeTab === 'saved') {
      setItems(saved)
      setLoading(false)
      setError('')
      return
    }
    const trimmed = query.trim()
    if (trimmed && trimmed.length < 2) {
      setItems([])
      setLoading(false)
      setError('')
      return
    }
    const cacheKey = `${endpoint}:${trimmed.toLowerCase()}`
    const cached = searchCache.current.get(cacheKey)
    if (cached) {
      setItems(cached)
      setLoading(false)
      setError('')
      return
    }
    const controller = new AbortController()
    const timer = window.setTimeout(async () => {
      setLoading(true)
      setError('')
      try {
        const path = trimmed ? `search/${endpoint}` : `trending/${endpoint}/week`
        const params = new URLSearchParams({ path })
        if (trimmed) {
          params.set('query', trimmed)
          params.set('include_adult', 'false')
        }
        const response = await fetch(`/api/tmdb?${params.toString()}`, {
          headers: { accept: 'application/json' },
          signal: controller.signal
        })
        if (!response.ok) throw new Error(response.status === 401 ? 'TMDB rejected its server API credential. Please check the hosting configuration.' : `Movie search failed (${response.status}).`)
        const data = await response.json() as Feed
        const results = data.results || []
        searchCache.current.set(cacheKey, results)
        if (searchCache.current.size > 80) searchCache.current.delete(searchCache.current.keys().next().value as string)
        setItems(results)
      } catch (err) {
        if (!controller.signal.aborted) setError(err instanceof Error ? err.message : 'Could not load titles.')
      } finally {
        if (!controller.signal.aborted) setLoading(false)
      }
    }, trimmed ? 140 : 0)
    return () => { controller.abort(); window.clearTimeout(timer) }
  }, [query, endpoint, activeTab, saved])

  const findDownloads = async () => {
    if (!selected) return
    setSourceLoading(true)
    setSourceError('')
    setSources([])
    try {
      const type = isTv(selected, activeTab) ? 'tv' : 'movie'
      const params = new URLSearchParams({ tmdbId: String(selected.id), type, season: String(season), episode: String(episode) })
      const response = await fetch('/api/downloads?' + params.toString())
      const data = await response.json() as { sources?: Source[]; errors?: Array<{ provider: string; message: string }>; error?: string }
      if (!response.ok) throw new Error(data.error || `Download lookup failed (${response.status}).`)
      const available = (data.sources || []).filter(source => Boolean(directDownload(source)))
      setSources(available)
      if (!available.length) {
        const details = (data.errors || []).map(item => `${item.provider}: ${item.message}`).join(' · ')
        setSourceError(details || 'No direct downloadable file was returned for this title. Streaming-only playlists are not shown.')
      }
    } catch (err) {
      setSourceError(err instanceof Error ? err.message : 'Could not find downloadable files.')
    } finally {
      setSourceLoading(false)
    }
  }

  const toggleSaved = (movie: Movie) => {
    setSaved(current => current.some(item => item.id === movie.id)
      ? current.filter(item => item.id !== movie.id)
      : [movie, ...current])
  }
  const isSaved = (movie: Movie) => saved.some(item => item.id === movie.id)
  const allCaptions = Array.from(new Map<string, Caption>(sources.flatMap(source => source.captions || []).filter(caption => caption.url).map(caption => [caption.url, caption] as [string, Caption])).values())

  return <div className="app-shell">
    <header className="topbar">
      <a className="brand" href="#"><span className="brand-mark"><Film size={21} fill="currentColor" /></span><span>MOVIE<span className="brand-accent">MAX</span></span></a>
      <nav className="desktop-nav">
        <button className={activeTab === 'movies' ? 'nav-active' : ''} onClick={() => { setActiveTab('movies'); setQuery('') }}>Movies</button>
        <button className={activeTab === 'tv' ? 'nav-active' : ''} onClick={() => { setActiveTab('tv'); setQuery('') }}>TV Shows</button>
        <button className={activeTab === 'saved' ? 'nav-active' : ''} onClick={() => setActiveTab('saved')}>My List</button>
      </nav>
      <button className="icon-button settings-button" aria-label="Settings" onClick={() => setSettings(true)}><Settings2 size={19}/></button>
    </header>

    <main>
      <section className="intro">
        <div className="eyebrow"><span className="live-dot"/> MOVIE & SERIES DOWNLOAD FINDER</div>
        <h1>Find it.<br/><em>Download it.</em></h1>
        <p>Search a title and find available movie files and matching subtitles.</p>
        <label className="search-box"><Search size={20}/><input value={query} onChange={event => setQuery(event.target.value)} placeholder="Search movies and TV shows..." aria-label="Search movies and TV shows" /><kbd>FAST SEARCH</kbd></label>
        {query.trim().length === 1 && <p className="search-hint">Type one more character to search.</p>}
      </section>

      <section className="catalogue">
        <div className="section-heading"><div><div className="eyebrow"><Clapperboard size={14}/> {activeTab === 'saved' ? 'YOUR COLLECTION' : query ? 'MATCHING TITLES' : 'POPULAR TITLES'}</div><h2>{activeTab === 'saved' ? 'My List' : query ? `Results for “${query}”` : activeTab === 'tv' ? 'Trending series' : 'Trending movies'}</h2></div><span className="result-count">{items.length} TITLES</span></div>
        {loading && <div className="state-message"><LoaderCircle className="spin-icon" size={18}/> Searching the catalogue…</div>}
        {error && <div className="state-message error-message">{error}</div>}
        {!loading && !error && items.length === 0 && <div className="empty-state">{activeTab === 'saved' ? 'Your list is empty. Save titles to find them here.' : query ? 'No titles found. Try a different spelling or title.' : 'No titles are available right now.'}</div>}
        <div className="movie-grid">{items.map(movie => <button className="movie-card" key={`${movie.media_type || endpoint}-${movie.id}`} onClick={() => { setSelected(movie); setSources([]); setSourceError('') }}>
          <div className="poster-wrap">{movie.poster_path ? <img src={image(movie.poster_path)} alt={titleOf(movie)} loading="lazy"/> : <div className="poster-fallback"><Film size={28}/></div>}<span className="rating"><Star size={12} fill="currentColor"/> {movie.vote_average?.toFixed(1) || '—'}</span><span className="poster-hover">VIEW DOWNLOADS</span></div>
          <span className="movie-title">{titleOf(movie)}</span><span className="movie-year">{yearOf(movie) || 'RELEASE DATE UNKNOWN'}</span>
        </button>)}</div>
      </section>
    </main>

    <footer className="site-footer"><span>© {new Date().getFullYear()} MOVIEMAX</span><span>DISCOVER · DOWNLOAD · ENJOY</span><p className="legal-disclaimer"><strong>DISCLAIMER:</strong> MovieMax does not own, host, upload, store, reproduce or distribute third-party movies or television programmes. It only links to external sources where distribution and downloading are authorised. All third-party content remains the responsibility of its respective provider. Users are responsible for ensuring they have the right to access and download content.</p></footer>

    {selected && <div className="modal-backdrop" onClick={() => setSelected(null)}><section className="detail-modal" onClick={event => event.stopPropagation()}>
      <button className="modal-close icon-button" onClick={() => setSelected(null)} aria-label="Close"><X/></button>
      {selected.backdrop_path && <img className="detail-backdrop" src={image(selected.backdrop_path, 'w1280')} alt=""/>}
      <div className="detail-content">
        <div className="eyebrow">DOWNLOAD DETAILS</div><h2>{titleOf(selected)}</h2>
        <div className="detail-meta"><span><Star size={14} fill="currentColor"/> {selected.vote_average?.toFixed(1) || '—'}</span><span>{yearOf(selected) || 'Release date unknown'}</span><span>{isTv(selected, activeTab) ? 'TV SERIES' : 'MOVIE'}</span></div>
        <p>{selected.overview || 'No synopsis is available for this title yet.'}</p>
        <button className={isSaved(selected) ? 'secondary-button saved-button' : 'secondary-button'} onClick={() => toggleSaved(selected)}>{isSaved(selected) ? <><Check size={16}/> Saved to My List</> : <><Bookmark size={16}/> Save title</>}</button>
        {isTv(selected, activeTab) && <div className="episode-controls"><label>Season<input type="number" min="1" max="99" value={season} onChange={event => setSeason(Math.max(1, Number(event.target.value) || 1))}/></label><label>Episode<input type="number" min="1" max="999" value={episode} onChange={event => setEpisode(Math.max(1, Number(event.target.value) || 1))}/></label></div>}
        <div className="source-panel">
          <div className="eyebrow"><Download size={14}/> AVAILABLE DOWNLOADS</div>
          <h3>{isTv(selected, activeTab) ? `Season ${season} · Episode ${episode}` : 'Choose a file quality'}</h3>
          <button className="primary-button lookup-button" onClick={findDownloads} disabled={sourceLoading}>{sourceLoading ? <><LoaderCircle className="spin-icon" size={16}/> Preparing download links…</> : <><Search size={16}/> Find download files</>}</button>
          {sourceError && <p className="stream-error">{sourceError}</p>}
          {sources.length > 0 && <div className="download-results">
            <div className="download-result-heading">MOVIE FILES <span>{sources.length} AVAILABLE</span></div>
            {sources.map((source, index) => <div className="download-row" key={source.provider + source.resolution + index}>
              <div className="download-info"><strong>{source.resolution || 'Available quality'}</strong><span>{source.provider} · {source.format}{source.size ? ` · ${formatSize(source.size)}` : ''}</span></div>
              <a className="download-button" href={downloadHref(directDownload(source), `${titleOf(selected)}${yearOf(selected) ? ` (${yearOf(selected)})` : ''} - ${source.resolution || 'Download'}.mp4`)} download={`${titleOf(selected)}${yearOf(selected) ? ` (${yearOf(selected)})` : ''} - ${source.resolution || 'Download'}.mp4`}><Download size={15}/> Download</a>
            </div>)}
            <div className="subtitle-section">
              <div className="download-result-heading"><span><Captions size={15}/> SUBTITLES</span><span>{allCaptions.length} FOUND</span></div>
              {allCaptions.length ? allCaptions.map((caption, index) => <div className="download-row subtitle-row" key={caption.url + index}>
                <div className="download-info"><strong>{caption.display || caption.language || 'Subtitle file'}</strong><span>{caption.language || 'Language not specified'}{caption.fileName ? ` · ${caption.fileName}` : ''}</span></div>
                <a className="download-button subtitle-button" href={caption.url} target="_blank" rel="noreferrer"><Captions size={15}/> Download subtitle</a>
              </div>) : <p className="subtitle-empty">No matching subtitle was returned by the available source. Subtitle search can be expanded with a dedicated authorised subtitle API.</p>}
            </div>
          </div>}
          <p className="playback-note">Only direct downloadable files are listed. Streaming-only playlists are excluded. Download availability, file size and subtitle matching depend on the external provider.</p>
        </div>
      </div>
    </section></div>}

    {settings && <div className="modal-backdrop" onClick={() => setSettings(false)}><section className="settings-modal" onClick={event => event.stopPropagation()}><button className="modal-close icon-button" onClick={() => setSettings(false)} aria-label="Close"><X/></button><div className="eyebrow">ABOUT MOVIEMAX</div><h2>Search made simple</h2><p>Movie and TV discovery is powered by TMDB through MovieMax's server connection. Visitors do not need to enter an API token.</p><p className="privacy-note">The TMDB access token is stored privately in the hosting environment and is not included in the public website code.</p><a className="text-link" href="https://www.themoviedb.org/" target="_blank" rel="noreferrer">About TMDB ↗</a></section></div>}
  </div>
}
