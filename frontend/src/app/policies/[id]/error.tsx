"use client";

import Link from "next/link";

export default function PolicyError({ retry }: { error: unknown; retry: () => void }) {
  return (
    <main className="page-shell shell">
      <div className="empty-state" role="alert">
        <h1>정책 정보를 불러오지 못했습니다.</h1>
        <p>응답이 늦거나 일시적인 연결 문제가 있습니다. 잠시 후 다시 시도해 주세요.</p>
        <button type="button" className="primary-link" onClick={() => retry()}>다시 시도</button>
        <Link className="text-link" href="/policies">정책 목록으로</Link>
      </div>
    </main>
  );
}
