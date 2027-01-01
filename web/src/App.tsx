import { useEffect, useMemo, useState } from 'react'
import { Bookmark, Check, Clapperboard, Compass, Film, Search, Settings2, Star, X } from 'lucide-react'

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

const API = 'https://api.themoviedb.org/3'
const image = (path: string | null, size = 'w500') => path ? `https://image.tmdb.org/t/p/${size}${path}` : ''
const titleOf = (movie: Movie) => movie.title || movie.name || 'Untitled'
const yearOf = (movie: Movie) => (movie.release_date || movie.first_air_date || '').slice(0, 4)

export default function App() {
  const [key, setKey] = useState(() => localStorage.getItem('moviemax_tmdb_key') || '')
  const [draftKey, setDraftKey] = useState(key)
  const [settings, setSettings] = useState(false)
  const [query, setQuery] = useState('')
  const [activeTab, setActiveTab] = useState<'movies' | 'tv' | 'saved'>('movies')
  const [items, setItems] = useState<Movie[]>([])
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')
  const [selected, setSelected] = useState<Movie | null>(null)
  const [sourceUrl, setSourceUrl] = useState('')
  const [saved, setSaved] = useState<Movie[]>(() => {
    try { return JSON.parse(localStorage.getItem('moviemax_saved') || '[]') as Movie[] } catch { return [] }
  })

  const endpoint = useMemo(() => activeTab === 'tv' ? 'tv' : 'movie', [activeTab])

  useEffect(() => {
    localStorage.setItem('moviemax_saved', JSON.stringify(saved))
  }, [saved])

  useEffect(() => {
    if (!key || activeTab === 'saved') {
      setItems(activeTab === 'saved' ? saved : [])
      return
    }
    const controller = new AbortController()
    const timer = window.setTimeout(async () => {
      setLoading(true)
      setError('')
      try {
        const path = query.trim()
          ? `/search/${endpoint}?query=${encodeURIComponent(query.trim())}&include_adult=false`
          : `/trending/${endpoint}/week`
        const response = await fetch(`${API}${path}`, { headers: { Authorization: `Bearer ${key}`, accept: 'application/json' }, signal: controller.signal })
        if (!response.ok) throw new Error(response.status === 401 ? 'TMDB rejected this API key. Check it in Settings.' : `TMDB request failed (${response.status}).`)
        const data = await response.json() as Feed
        setItems(data.results || [])
      } catch (err) {
        if (!controller.signal.aborted) setError(err instanceof Error ? err.message : 'Could not load titles.')
      } finally {
        if (!controller.signal.aborted) setLoading(false)
      }
    }, query ? 250 : 0)
    return () => { controller.abort(); window.clearTimeout(timer) }
  }, [key, query, endpoint, activeTab, saved])

  const toggleSaved = (movie: Movie) => {
    setSaved(current => current.some(item => item.id === movie.id)
      ? current.filter(item => item.id !== movie.id)
      : [movie, ...current])
  }
  const isSaved = (movie: Movie) => saved.some(item => item.id === movie.id)

  return <div className="app-shell">
    <header className="topbar">
      <a className="brand" href="#"><span className="brand-mark"><Film size={21} fill="currentColor" /></span><span>MOVIE<span className="brand-accent">MAX</span></span></a>
      <nav className="desktop-nav">
        <button className={activeTab === 'movies' ? 'nav-active' : ''} onClick={() => { setActiveTab('movies'); setQuery('') }}>Discover</button>
        <button className={activeTab === 'tv' ? 'nav-active' : ''} onClick={() => { setActiveTab('tv'); setQuery('') }}>TV Shows</button>
        <button className={activeTab === 'saved' ? 'nav-active' : ''} onClick={() => setActiveTab('saved')}>My List</button>
      </nav>
      <button className="icon-button settings-button" aria-label="Settings" onClick={() => { setDraftKey(key); setSettings(true) }}><Settings2 size={19}/></button>
    </header>

    <main>
      <section className="intro">
        <div className="eyebrow"><span className="live-dot"/> YOUR NEXT SCREEN OBSESSION</div>
        <h1>Stories worth<br/><em>staying in for.</em></h1>
        <p>Explore the films and series everyone will be talking about.</p>
        <label className="search-box"><Search size={20}/><input value={query} onChange={event => setQuery(event.target.value)} placeholder="Search movies and shows..." /><kbd>⌘ K</kbd></label>
      </section>

      {!key && activeTab !== 'saved' ? <section className="setup-card">
        <div className="setup-icon"><Clapperboard size={25}/></div><div><h2>Connect your movie catalogue</h2><p>Add your free TMDB API Read Access Token in settings to load live movie and TV listings.</p><button className="primary-button" onClick={() => setSettings(true)}>Set up MovieMax <span>→</span></button></div>
      </section> : <section className="catalogue">
        <div className="section-heading"><div><div className="eyebrow"><Compass size={14}/> {activeTab === 'saved' ? 'YOUR COLLECTION' : query ? 'SEARCH RESULTS' : 'CURATED FOR YOU'}</div><h2>{activeTab === 'saved' ? 'My List' : query ? `Results for “${query}”` : activeTab === 'tv' ? 'Trending series' : 'Trending this week'}</h2></div><span className="result-count">{items.length} TITLES</span></div>
        {loading && <div className="state-message">Finding something great…</div>}
        {error && <div className="state-message error-message">{error}</div>}
        {!loading && !error && items.length === 0 && <div className="empty-state">{activeTab === 'saved' ? 'Your watchlist is empty. Save titles to find them here.' : 'No titles found. Try another search.'}</div>}
        <div className="movie-grid">{items.map(movie => <button className="movie-card" key={movie.id} onClick={() => setSelected(movie)}>
          <div className="poster-wrap">{movie.poster_path ? <img src={image(movie.poster_path)} alt={titleOf(movie)} loading="lazy"/> : <div className="poster-fallback"><Film size={28}/></div>}<span className="rating"><Star size={12} fill="currentColor"/> {movie.vote_average?.toFixed(1) || '—'}</span><span className="poster-hover">VIEW DETAILS</span></div>
          <span className="movie-title">{titleOf(movie)}</span><span className="movie-year">{yearOf(movie) || 'COMING SOON'}</span>
        </button>)}</div>
      </section>}
    </main>

    <footer><span>© {new Date().getFullYear()} MOVIEMAX</span><span>MADE FOR THE LOVE OF STORIES</span></footer>

    {selected && <div className="modal-backdrop" onClick={() => { setSelected(null); setSourceUrl('') }}><section className="detail-modal" onClick={event => event.stopPropagation()}>
      <button className="modal-close icon-button" onClick={() => { setSelected(null); setSourceUrl('') }} aria-label="Close"><X/></button>
      {selected.backdrop_path && <img className="detail-backdrop" src={image(selected.backdrop_path, 'w1280')} alt=""/>}
      <div className="detail-content"><div className="eyebrow">MOVIEMAX SELECTION</div><h2>{titleOf(selected)}</h2><div className="detail-meta"><span><Star size={14} fill="currentColor"/> {selected.vote_average?.toFixed(1) || '—'}</span><span>{yearOf(selected) || 'Release date unknown'}</span><span>{selected.media_type === 'tv' || activeTab === 'tv' ? 'TV SERIES' : 'MOVIE'}</span></div><p>{selected.overview || 'No synopsis is available for this title yet.'}</p><button className={isSaved(selected) ? 'secondary-button saved-button' : 'primary-button'} onClick={() => toggleSaved(selected)}>{isSaved(selected) ? <><Check size={17}/> Added to My List</> : <><Bookmark size={17}/> Add to My List</>}</button><div className="source-panel">
        <label className="field-label" htmlFor="movie-source">Your authorised video link</label>
        <input id="movie-source" className="token-input" type="url" value={sourceUrl} onChange={event => setSourceUrl(event.target.value)} placeholder="Paste a direct MP4 or HLS (.m3u8) URL"/>
        {sourceUrl && <div className="player-wrap"><video controls playsInline preload="metadata" src={sourceUrl}>Your browser does not support this video.</video><a className="text-link" href={sourceUrl} target="_blank" rel="noreferrer">Open source ↗</a><a className="text-link" href={sourceUrl} download>Download file ↧</a></div>}
        <p className="playback-note">Playback works only with direct media links that permit browser access. MP4 downloads depend on the source server allowing downloads; an HLS playlist is not a single downloadable movie file. Use links you are authorised to access.</p>
      </div></div>
    </section></div>}

    {settings && <div className="modal-backdrop" onClick={() => setSettings(false)}><section className="settings-modal" onClick={event => event.stopPropagation()}><button className="modal-close icon-button" onClick={() => setSettings(false)} aria-label="Close"><X/></button><div className="eyebrow">PREFERENCES</div><h2>MovieMax settings</h2><p>Connect TMDB to power movie and TV discovery. Your token stays in this browser.</p><label className="field-label">TMDB API Read Access Token</label><input className="token-input" type="password" value={draftKey} onChange={event => setDraftKey(event.target.value)} placeholder="Paste your TMDB bearer token"/><div className="settings-actions"><button className="secondary-button" onClick={() => setSettings(false)}>Cancel</button><button className="primary-button" onClick={() => { const next = draftKey.trim(); setKey(next); localStorage.setItem('moviemax_tmdb_key', next); setSettings(false) }}>Save token</button></div><a className="text-link" href="https://www.themoviedb.org/settings/api" target="_blank" rel="noreferrer">Get an API token from TMDB ↗</a><p className="privacy-note">For this first web build, the token is stored locally in your browser and is not sent to MovieMax servers.</p></section></div>}
  </div>
}