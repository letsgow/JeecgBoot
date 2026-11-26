import {
  batchImportTextbookFiles,
  deleteTextbookFile,
  fetchTextbookBooks,
  fetchTextbookFile,
  fetchTextbookFileVersion,
  fetchTextbookFileVersions,
  fetchTextbookFiles,
  fetchTextbookHealth,
  fetchTextbookManifest,
  rollbackTextbookFile,
  saveTextbookFile,
  type TextbookContentType,
} from '../../TextbookPortal.api';

export async function fetchContentHealth() {
  return await fetchTextbookHealth();
}

export async function fetchContentBooks() {
  const books = (await fetchTextbookBooks()) || [];
  return { books };
}

export async function fetchContentManifest(bookId: string) {
  const types = (await fetchTextbookManifest(bookId)) || {};
  return { bookId, types, revmap: {} };
}

export async function fetchContentFiles(bookId: string, type: TextbookContentType) {
  const files = (await fetchTextbookFiles(bookId, type)) || [];
  return { bookId, type, files };
}

export async function fetchContentFile(bookId: string, type: TextbookContentType, id: string) {
  const doc = await fetchTextbookFile(bookId, type, id);
  return {
    ok: true,
    bookId,
    type,
    id,
    content: doc?.content ?? '',
    rev: doc?.rev ?? null,
    source: 'database',
    updatedBy: doc?.updatedBy,
    updatedAt: doc?.updatedAt,
  };
}

export async function saveContentFile({
  bookId,
  type,
  id,
  content,
  rev = null,
  force = false,
}: {
  bookId: string;
  type: TextbookContentType;
  id: string;
  content: string;
  rev?: number | null;
  force?: boolean;
}) {
  const res: any = await saveTextbookFile({ bookId, type, id, content, rev, force });
  if (res && res.code === 409) {
    const err: any = new Error(res.message || '内容已被其他人修改');
    err.status = 409;
    err.code = 'CONFLICT';
    err.payload = res.result || {};
    throw err;
  }
  if (res && res.success === false) {
    throw new Error(res.message || '保存失败');
  }
  const r = res?.result || res || {};
  return { ok: true, bookId, type, id, rev: r.rev, content: r.content ?? content };
}

export async function saveContentBatch({
  bookId,
  files,
}: {
  bookId: string;
  files: { type: TextbookContentType; id: string; content: string }[];
}) {
  return await batchImportTextbookFiles({ bookId, files });
}

export async function deleteContentFile(bookId: string, type: TextbookContentType, id: string) {
  return await deleteTextbookFile(bookId, type, id);
}

export async function fetchContentVersions(bookId: string, type: TextbookContentType, id: string) {
  const versions = (await fetchTextbookFileVersions(bookId, type, id)) || [];
  return { versions };
}

export async function fetchContentVersion(bookId: string, type: TextbookContentType, id: string, file: string | number) {
  const rev = typeof file === 'number' ? file : Number(String(file).replace(/^v/i, ''));
  const res = await fetchTextbookFileVersion(bookId, type, id, rev);
  return { content: res?.content ?? '', rev: res?.rev ?? rev };
}

export async function rollbackContent({
  bookId,
  type,
  id,
  file,
  rev,
}: {
  bookId: string;
  type: TextbookContentType;
  id: string;
  file?: string;
  rev?: number;
}) {
  const targetRev = rev ?? Number(String(file || '').replace(/^v/i, ''));
  return await rollbackTextbookFile({ bookId, type, id, rev: targetRev });
}
