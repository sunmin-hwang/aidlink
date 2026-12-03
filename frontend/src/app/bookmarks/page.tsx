"use client";

import Link from "next/link";
import { useCallback, useEffect, useRef, useState } from "react";
import { apiFetch, ApiError } from "../../lib/api";
import { paginationItems } from "../../lib/pagination";
import { PolicySummaryCard } from "../../components/PolicySummaryCard";
import { FeedbackState } from "../../components/FeedbackState";
import type { PolicyBookmarkPage } from "../../lib/types";

const PAGE_SIZE = 12;
type BookmarkError = { kind: "session" | "load" | "remove"; message: string };

function bookmarkError(caught: unknown, kind: "load" | "remove"): BookmarkError {
  if (caught instanceof ApiError && caught.status === 401) {
    return { kind: "session", message: "로그인 후 저장한 정책을 확인할 수 있습니다." };
  }
  return {
    kind,
    message: kind === "load"
      ? "잠시 후 다시 불러와 주세요."
      : "목록을 다시 불러온 뒤 저장 상태를 확인해 주세요.",
  };
}

export default function BookmarksPage() {
  const [page, setPage] = useState(1);
  const [result, setResult] = useState<PolicyBookmarkPage | null>(null);
  const [loading, setLoading] = useState(true);
  const [removingId, setRemovingId] = useState<number | null>(null);
  const [error, setError] = useState<BookmarkError | null>(null);
  const requestSequence = useRef(0);
  const headingRef = useRef<HTMLHeadingElement>(null);

  const loadBookmarks = useCallback(async (targetPage: number) => {
    const requestId = ++requestSequence.current;
    setLoading(true);
    setError(null);
    try {
      const bookmarkPage = await apiFetch<PolicyBookmarkPage>(
        `/api/v1/me/bookmarks?page=${Math.max(targetPage - 1, 0)}&size=${PAGE_SIZE}`,
      );
      if (requestSequence.current !== requestId) return false;
      setResult(bookmarkPage);
      const normalizedPage = bookmarkPage.page + 1;
      if (normalizedPage !== targetPage) setPage(normalizedPage);
      return true;
    } catch (caught) {
      if (requestSequence.current !== requestId) return false;
      setResult(null);
      setError(bookmarkError(caught, "load"));
      return false;
    } finally {
      if (requestSequence.current === requestId) setLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadBookmarks(page);
  }, [loadBookmarks, page]);

  async function removeBookmark(policyId: number) {
    if (removingId !== null || loading) return;
    setRemovingId(policyId);
    setError(null);
    try {
      await apiFetch<void>(`/api/v1/me/bookmarks/${policyId}`, { method: "DELETE" });
      if (await loadBookmarks(page)) headingRef.current?.focus();
    } catch (caught) {
      setError(bookmarkError(caught, "remove"));
    } finally {
      setRemovingId(null);
    }
  }

  return (
    <main className="page-shell shell policy-explorer">
      <header className="page-heading">
        <span className="eyebrow">02 — SAVED</span>
        <h1 ref={headingRef} tabIndex={-1}>다시 보고 싶은 정책을<br />한곳에 모았습니다.</h1>
      </header>

      {error && <FeedbackState error title={error.kind === "session" ? "다시 로그인해 주세요." : error.kind === "remove" ? "저장 해제를 확인하지 못했습니다." : "저장한 정책을 불러오지 못했습니다."} description={error.message}>
        {error.kind === "session" ? (
          <Link className="primary-link" href="/auth?next=/bookmarks">로그인</Link>
        ) : (
          <button className="primary compact" type="button" disabled={loading} onClick={() => void loadBookmarks(page)}>다시 불러오기</button>
        )}
      </FeedbackState>}
      {result && !error && (
        <div className="list-heading" aria-live="polite">
          <strong>{result.totalElements.toLocaleString("ko-KR")}개 저장</strong>
          <span>{result.totalPages > 0 ? `${result.page + 1} / ${result.totalPages} 페이지` : "저장한 정책 없음"}</span>
        </div>
      )}

      {error ? null : loading && !result ? (
        <FeedbackState title="저장한 정책을 불러오고 있습니다." description="잠시만 기다려 주세요." />
      ) : result?.content.length ? (
        <div className="catalog-grid bookmark-grid" aria-busy={loading || removingId !== null} data-pending={loading ? "" : undefined}>
          {result.content.map((policy) => (
            <PolicySummaryCard policy={policy} key={policy.id} actions={
                <button disabled={removingId !== null || loading} type="button" aria-label={`${policy.name} 저장 해제`} onClick={() => removeBookmark(policy.id)}>
                  {removingId === policy.id ? "정리 중…" : "저장 해제"}
                </button>
            } />
          ))}
        </div>
      ) : !error ? (
        <FeedbackState title="아직 저장한 정책이 없습니다." description="관심 있는 정책을 저장하면 이곳에서 다시 확인할 수 있습니다.">
          <Link className="primary-link" href="/policies">정책 찾아보기</Link>
        </FeedbackState>
      ) : null}

      {!error && result && result.totalPages > 1 && (
        <nav className="pagination" aria-label="저장한 정책 페이지">
          <button className="pagination-direction" disabled={result.first || loading || removingId !== null} type="button" onClick={() => setPage((current) => Math.max(current - 1, 1))}>이전</button>
          <div className="pagination-pages">
            {paginationItems(result.page + 1, result.totalPages).map((item) => typeof item === "number" ? (
              <button
                aria-current={item === result.page + 1 ? "page" : undefined}
                aria-label={`${item}페이지로 이동`}
                className={`pagination-page${item === result.page + 1 ? " current" : ""}`}
                disabled={loading || removingId !== null}
                key={item}
                type="button"
                onClick={() => setPage(item)}
              >{item}</button>
            ) : <span className="pagination-ellipsis" aria-hidden="true" key={item}>…</span>)}
          </div>
          <button className="pagination-direction" disabled={result.last || loading || removingId !== null} type="button" onClick={() => setPage((current) => current + 1)}>다음</button>
        </nav>
      )}
    </main>
  );
}
