"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import { useRef } from "react";
import { AuthControls, useHeaderSession } from "./AuthControls";

const serviceLinks = [
  { href: "/policies", label: "정책 찾기" },
  { href: "/bookmarks", label: "저장 정책" },
  { href: "/analysis", label: "맞춤 분석" },
  { href: "/simulation", label: "상황 변화" },
  { href: "/briefings", label: "정책 브리핑" },
];

export function Navigation() {
  const pathname = usePathname();
  if (pathname === "/auth" || pathname.startsWith("/auth/")) {
    return (
      <header className="auth-site-header">
        <nav className="auth-nav shell" aria-label="인증 화면">
          <Link className="brand auth-brand" href="/" aria-label="AIDLINK 서비스 소개로 돌아가기">
            <svg aria-hidden="true" viewBox="0 0 32 32">
              <path d="m13 9.5-2.5 2.5a5.5 5.5 0 0 0 7.8 7.8l2.4-2.4M19 22.5l2.5-2.5a5.5 5.5 0 0 0-7.8-7.8l-2.4 2.4M12.5 19.5l7-7" />
            </svg>
            <span className="brand-name">AID<span>LINK</span></span>
          </Link>
          <Link className="auth-back-link" href="/">
            서비스 소개로 돌아가기 <span aria-hidden="true">↗</span>
          </Link>
        </nav>
      </header>
    );
  }

  return <ServiceNavigation pathname={pathname} />;
}

function ServiceNavigation({ pathname }: { pathname: string }) {
  const session = useHeaderSession();
  const mobileMenu = useRef<HTMLDetailsElement>(null);
  const isActive = (href: string) => pathname === href || pathname.startsWith(`${href}/`);

  function closeMenu() {
    mobileMenu.current?.removeAttribute("open");
  }

  function renderServiceLinks(onNavigate?: () => void) {
    return serviceLinks.map(({ href, label }) => (
      <Link key={href} href={href} aria-current={isActive(href) ? "page" : undefined}
        className={isActive(href) ? "active" : undefined} onNavigate={onNavigate}>{label}</Link>
    ));
  }

  return (
    <header className="site-header">
      <nav className="nav shell" aria-label="주요 메뉴">
        <Link className="brand" href="/policies">
          <svg aria-hidden="true" viewBox="0 0 32 32">
            <path d="m13 9.5-2.5 2.5a5.5 5.5 0 0 0 7.8 7.8l2.4-2.4M19 22.5l2.5-2.5a5.5 5.5 0 0 0-7.8-7.8l-2.4 2.4M12.5 19.5l7-7" />
          </svg>
          <span className="brand-name">AID<span>LINK</span></span>
        </Link>
        <div className="nav-links">
          {renderServiceLinks()}
        </div>
        <div className="nav-actions">
          <div className="desktop-auth-controls">
            <AuthControls session={session} />
          </div>
          <details className="mobile-navigation" key={pathname} ref={mobileMenu} onKeyDown={event => {
            if (event.key !== "Escape" || !event.currentTarget.open) return;
            event.preventDefault();
            closeMenu();
            event.currentTarget.querySelector("summary")?.focus();
          }}>
            <summary>
              <span className="mobile-menu-symbol" aria-hidden="true"></span>
              <span>메뉴</span>
            </summary>
            <div className="mobile-navigation-panel">
              {renderServiceLinks(closeMenu)}
              <div className="mobile-auth-controls">
                <AuthControls session={session} onNavigate={closeMenu} />
              </div>
            </div>
          </details>
        </div>
      </nav>
    </header>
  );
}

