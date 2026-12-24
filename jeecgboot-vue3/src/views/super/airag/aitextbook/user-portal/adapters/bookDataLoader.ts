import {
  fetchGraphData,
  fetchTextbookBookDetail,
  fetchTextbookBooks,
  fetchTextbookFile,
  fetchTextbookManifest,
  fetchTextbookModules,
  type TextbookContentType,
} from '../../TextbookPortal.api';

const detailCache = new Map<string, any>();
const manifestCache = new Map<string, Record<string, string[]>>();
const modulesCache = new Map<string, any>();
const docCache = new Map<string, string>();
const revCache = new Map<string, Record<string, number>>();
let booksCache: any[] | null = null;

export function getCurrentBookId(): string {
  const match = window.location.pathname.match(/\/textbook-portal\/[^/]+\/([^/]+)/);
  if (match && match[1]) return match[1];
  return localStorage.getItem('currentBookId') || '';
}

export function invalidateContentCache(bookId?: string) {
  if (!bookId) {
    detailCache.clear();
    manifestCache.clear();
    modulesCache.clear();
    docCache.clear();
    revCache.clear();
    booksCache = null;
    return;
  }
  detailCache.delete(bookId);
  manifestCache.delete(bookId);
  modulesCache.delete(bookId);
  revCache.delete(bookId);
  for (const key of Array.from(docCache.keys())) {
    if (key.startsWith(`${bookId}:`)) docCache.delete(key);
  }
}

export async function warmContentManifest(bookId?: string) {
  const bid = bookId || getCurrentBookId();
  if (!bid) return {};
  if (!manifestCache.has(bid)) {
    const manifest = (await fetchTextbookManifest(bid)) || {};
    manifestCache.set(bid, manifest);
  }
  return manifestCache.get(bid) || {};
}

export function getContentRevmap(bookId?: string, type?: string) {
  const bid = bookId || getCurrentBookId();
  return revCache.get(`${bid}:${type || ''}`) || {};
}

export async function getAvailableContentIds(bookId: string, type: TextbookContentType): Promise<string[]> {
  const manifest = await warmContentManifest(bookId);
  return manifest[type] || [];
}

export async function listIdeoContentLessonIds(bookId?: string): Promise<string[]> {
  return getAvailableContentIds(bookId || getCurrentBookId(), 'ideology');
}

export async function listKpLessonIds(bookId?: string): Promise<string[]> {
  return getAvailableContentIds(bookId || getCurrentBookId(), 'kp');
}

export function getCatalogPath(bookId?: string) {
  return `pg://${bookId || getCurrentBookId()}/catalog`;
}

export function getPodcastsPath(bookId?: string) {
  return `pg://${bookId || getCurrentBookId()}/podcasts`;
}

export function getModulesConfigPath(bookId?: string) {
  return `pg://${bookId || getCurrentBookId()}/modules`;
}

export function getCardDataPath(lessonId: string, bookId?: string) {
  return `pg://${bookId || getCurrentBookId()}/card/${lessonId}`;
}

export function getIdeoContentPath(lessonId: string, bookId?: string) {
  return `pg://${bookId || getCurrentBookId()}/ideology/${lessonId}`;
}

export function getKpContentPath(lessonId: string, bookId?: string) {
  return `pg://${bookId || getCurrentBookId()}/kp/${lessonId}`;
}

export function getGraphDataPath(bookId?: string) {
  return `pg://${bookId || getCurrentBookId()}/graph`;
}

export async function graphFileExists(bookId?: string) {
  const bid = bookId || getCurrentBookId();
  if (!bid) return false;
  try {
    const g = await fetchGraphData(bid);
    return Boolean(g?.entities?.length);
  } catch {
    return false;
  }
}

async function getBookDetail(bookId: string) {
  if (!detailCache.has(bookId)) {
    detailCache.set(bookId, await fetchTextbookBookDetail(bookId));
  }
  return detailCache.get(bookId);
}

export async function loadJsonConfig(path: string): Promise<any> {
  if (!path) return null;
  if (path.includes('books.json')) {
    if (!booksCache) {
      const list = (await fetchTextbookBooks()) || [];
      booksCache = list.map((b) => ({
        ...b,
        id: b.bookId,
        cover: b.cover && b.cover.startsWith('src/config/bookData/')
          ? b.cover.replace(/^src\/config\/bookData\//, '/textbook-covers/')
          : b.cover,
      }));
    }
    return booksCache;
  }

  const legacy = path.match(/bookData\/([^/]+)\/([^/]+)(?:\/([^/]+))?$/);
  if (legacy) {
    const [, bid, seg1, seg2] = legacy;
    if (seg1 === 'catalog.json') return loadJsonConfig(`pg://${bid}/catalog`);
    if (seg1 === 'podcasts.json') return loadJsonConfig(`pg://${bid}/podcasts`);
    if (seg1 === 'modules.json') return loadJsonConfig(`pg://${bid}/modules`);
    if (seg1 === 'graph.json') return loadJsonConfig(`pg://${bid}/graph`);
    if (seg1 === 'cardData' && seg2) return loadJsonConfig(`pg://${bid}/card/${seg2.replace(/\.json$/i, '')}`);
  }

  const m = path.match(/^pg:\/\/([^/]+)\/([^/]+)(?:\/(.+))?$/);
  if (m) {
    const [, bid, kind, id] = m;
    if (kind === 'catalog') {
      const detail = await getBookDetail(bid);
      return detail?.catalog ?? [];
    }
    if (kind === 'podcasts') {
      const detail = await getBookDetail(bid);
      return detail?.podcasts ?? [];
    }
    if (kind === 'modules') {
      if (!modulesCache.has(bid)) {
        try {
          const res = await fetchTextbookModules(bid);
          const online = Array.isArray(res?.onlineModules) ? res.onlineModules : [];
          modulesCache.set(bid, {
            enabledModules: online,
            modules: res?.modules || [],
            chatApp: res?.chatApp || null,
            bookEnabled: res?.bookEnabled !== false,
          });
        } catch {
          modulesCache.set(bid, {
            enabledModules: ['ideological', 'knowledge-points', 'podcast', 'knowledge-cards', 'knowledge-graph'],
          });
        }
      }
      return modulesCache.get(bid);
    }
    if (kind === 'graph') {
      return await fetchGraphData(bid);
    }
    if ((kind === 'card' || kind === 'podcast' || kind === 'unitGraph') && id) {
      const text = await loadMarkdownContent(path);
      return text ? JSON.parse(text) : null;
    }
  }
  return null;
}

export async function loadMarkdownContent(path: string): Promise<string> {
  if (!path) return '';
  let bid = '';
  let type = '';
  let id = '';
  const m = path.match(/^pg:\/\/([^/]+)\/([^/]+)\/(.+)$/);
  if (m) {
    [, bid, type, id] = m;
  } else {
    const legacy = path.match(/bookData\/([^/]+)\/(KP|recommendIdeoContent|cardData)\/([^/]+)$/);
    if (!legacy) return '';
    bid = legacy[1];
    type = legacy[2] === 'KP' ? 'kp' : legacy[2] === 'recommendIdeoContent' ? 'ideology' : 'card';
    id = legacy[3].replace(/\.(md|json)$/i, '');
  }
  const cacheKey = `${bid}:${type}:${id}`;
  if (docCache.has(cacheKey)) return docCache.get(cacheKey)!;
  const doc = await fetchTextbookFile(bid, type as TextbookContentType, id);
  const text = doc?.content ?? '';
  docCache.set(cacheKey, text);
  if (doc?.rev) {
    const rmap = revCache.get(`${bid}:${type}`) || {};
    rmap[id] = doc.rev;
    revCache.set(`${bid}:${type}`, rmap);
  }
  return text;
}
