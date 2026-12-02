import Link from "next/link";

export default function PolicyNotFound() {
  return (
    <main className="page-shell shell">
      <div className="empty-state">
        <h1>정책을 찾을 수 없습니다.</h1>
        <p>정책 번호가 올바르지 않거나 현재 제공되지 않는 정책입니다. 목록에서 다시 찾아주세요.</p>
        <Link className="primary-link" href="/policies">정책 목록으로</Link>
      </div>
    </main>
  );
}
