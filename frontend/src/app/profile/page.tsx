"use client";

import Link from "next/link";
import { useCallback, useEffect, useRef, useState } from "react";
import { apiFetch, ApiError } from "../../lib/api";
import {
  BUSINESS_STATUS_OPTIONS,
  EMPLOYMENT_STATUS_OPTIONS,
  HOME_OWNERSHIP_OPTIONS,
  HOUSEHOLD_TYPE_OPTIONS,
  HOUSING_TYPE_OPTIONS,
  MARITAL_STATUS_OPTIONS,
  REGION_OPTIONS,
  STUDENT_STATUS_OPTIONS,
} from "../../lib/policy-display";
import { loadProfile, saveProfile } from "../../lib/profile-storage";
import { FeedbackState } from "../../components/FeedbackState";
import type {
  BusinessStatus,
  EmploymentStatus,
  HomeOwnership,
  MaritalStatus,
  RegionCode,
  StudentStatus,
  UserProfile,
} from "../../lib/types";

const emptyProfile: UserProfile = {
  birthDate: null,
  regionCode: null,
  employmentStatus: null,
};

function optionalNumber(value: string): number | null {
  return value === "" ? null : Number(value);
}

function optionalSelection<T extends string>(value: string): T | null {
  return value === "" ? null : value as T;
}

export default function ProfilePage() {
  const [profile, setProfile] = useState<UserProfile>(emptyProfile);
  const [showDetails, setShowDetails] = useState(false);
  const [saved, setSaved] = useState(false);
  const [authenticated, setAuthenticated] = useState<boolean | null>(null);
  const [message, setMessage] = useState<string | null>(null);
  const [loadState, setLoadState] = useState<"loading" | "ready" | "error" | "session">("loading");
  const [submitting, setSubmitting] = useState(false);
  const [sessionExpired, setSessionExpired] = useState(false);
  const requestSequence = useRef(0);
  const submittingRef = useRef(false);

  const load = useCallback(async () => {
    const requestId = ++requestSequence.current;
    setLoadState("loading");
    const stored = loadProfile();
    try {
      const session = await apiFetch<{ authenticated: boolean }>("/api/v1/auth/me");
      if (requestSequence.current !== requestId) return;
      setAuthenticated(session.authenticated);
      if (!session.authenticated) {
        setProfile(stored ?? emptyProfile);
      } else {
        const serverProfile = await apiFetch<UserProfile>("/api/v1/me/profile");
        if (requestSequence.current !== requestId) return;
        const hasServerValue = Object.values(serverProfile).some((value) => value !== null && value !== "");
        setProfile(hasServerValue ? serverProfile : stored ?? serverProfile);
      }
      setLoadState("ready");
    } catch (caught) {
      if (requestSequence.current !== requestId) return;
      setLoadState(caught instanceof ApiError && caught.status === 401 ? "session" : "error");
    }
  }, []);

  useEffect(() => {
    void load();
    return () => { requestSequence.current++; };
  }, [load]);

  function update<K extends keyof UserProfile>(key: K, value: UserProfile[K]) {
    setSaved(false);
    setMessage(null);
    setProfile((current) => ({ ...current, [key]: value }));
  }

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (loadState !== "ready" || sessionExpired || submittingRef.current) return;
    submittingRef.current = true;
    setSubmitting(true);
    setSaved(false);
    setMessage(null);
    const requestId = requestSequence.current;
    try {
      if (authenticated) {
        const persisted = await apiFetch<UserProfile>("/api/v1/me/profile", {
          method: "PUT",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify(profile),
        });
        if (requestSequence.current !== requestId) return;
        setProfile(persisted);
        saveProfile(persisted);
        setMessage("프로필을 저장했습니다.");
      } else {
        if (!saveProfile(profile)) {
          setMessage("브라우저에 저장하지 못했습니다. 로그인 후 다시 시도해 주세요.");
          return;
        }
        setMessage("브라우저에만 임시 저장했습니다. 분석하려면 로그인해 주세요.");
      }
      setSaved(true);
    } catch (caught) {
      if (requestSequence.current !== requestId) return;
      if (caught instanceof ApiError && caught.status === 401) setSessionExpired(true);
      setMessage(caught instanceof ApiError && caught.status === 401
        ? "로그인 정보가 만료되었습니다. 다시 로그인해 주세요."
        : "저장 결과를 확인하지 못했습니다. 다시 저장해 주세요.");
    } finally {
      submittingRef.current = false;
      if (requestSequence.current === requestId) setSubmitting(false);
    }
  }

  return (
    <main className="page-shell shell narrow-page profile-page">
      <header className="page-heading">
        <span className="eyebrow">02 — PROFILE</span>
        <h1>내 조건을<br />알려주세요.</h1>
        <p>모르는 항목은 비워두세요. 미입력만으로 탈락 처리하지 않습니다.</p>
      </header>

      {loadState === "loading" && <FeedbackState title="프로필을 불러오고 있습니다." description="잠시만 기다려 주세요." />}
      {loadState === "error" && <FeedbackState error title="프로필을 불러오지 못했습니다." description="잠시 후 다시 불러와 주세요.">
        <button className="primary compact" type="button" onClick={() => void load()}>다시 불러오기</button>
      </FeedbackState>}
      {loadState === "session" && <FeedbackState error title="다시 로그인해 주세요." description="로그인 후 프로필을 확인할 수 있습니다.">
        <Link className="primary-link" href="/auth?next=/profile">로그인</Link>
      </FeedbackState>}

      {loadState === "ready" && <form className="profile-form" onSubmit={submit} aria-busy={submitting}>
        <fieldset className="profile-fields" disabled={submitting || sessionExpired} aria-label="프로필 입력">
        <section className="form-section">
          <div className="section-heading">
            <span>01</span>
            <div><h2>기본 정보</h2></div>
          </div>
          <div className="form-grid">
            <label>생년월일<input type="date" value={profile.birthDate ?? ""} onChange={(event) => update("birthDate", event.target.value || null)} /></label>
            <label>거주지역<select value={profile.regionCode ?? ""} onChange={(event) => update("regionCode", optionalSelection<RegionCode>(event.target.value))}>
              <option value="">선택하지 않음</option>
              {REGION_OPTIONS.map((option) => <option value={option.value} key={option.value}>{option.label}</option>)}
            </select></label>
            <label>현재 상태<select value={profile.employmentStatus ?? ""} onChange={(event) => update("employmentStatus", optionalSelection<EmploymentStatus>(event.target.value))}>
              <option value="">선택하지 않음</option>
              {EMPLOYMENT_STATUS_OPTIONS.map((option) => <option value={option.value} key={option.value}>{option.label}</option>)}
            </select></label>
            <label>학생 상태<select value={profile.studentStatus ?? ""} onChange={(event) => update("studentStatus", optionalSelection<StudentStatus>(event.target.value))}>
              <option value="">선택하지 않음</option>
              {STUDENT_STATUS_OPTIONS.map((option) => <option value={option.value} key={option.value}>{option.label}</option>)}
            </select></label>
          </div>
        </section>

        <button className="details-toggle" type="button" aria-expanded={showDetails} aria-controls={showDetails ? "profile-additional" : undefined} onClick={() => setShowDetails((current) => !current)}>
          {showDetails ? "추가 정보 접기" : "추가 정보 입력"}<span aria-hidden="true">{showDetails ? "−" : "+"}</span>
        </button>

        {showDetails && (
          <section className="form-section optional-section" id="profile-additional">
            <div className="section-heading">
              <span>02</span>
              <div><h2>추가 정보</h2></div>
            </div>
            <fieldset className="profile-group"><legend>소득·근로</legend><div className="form-grid">
              <label>월 개인소득(원)<input min="0" type="number" value={profile.personalMonthlyIncome ?? ""} onChange={(event) => update("personalMonthlyIncome", optionalNumber(event.target.value))} /></label>
              <label>월 가구소득(원)<input min="0" type="number" value={profile.householdMonthlyIncome ?? ""} onChange={(event) => update("householdMonthlyIncome", optionalNumber(event.target.value))} /></label>
              <label>기준중위소득 비율(%)<input min="0" type="number" value={profile.medianIncomeRatio ?? ""} onChange={(event) => update("medianIncomeRatio", optionalNumber(event.target.value))} /></label>
              <label>주당 근로시간(시간)<input min="0" max="168" type="number" value={profile.weeklyWorkHours ?? ""} onChange={(event) => update("weeklyWorkHours", optionalNumber(event.target.value))} /></label>
            </div></fieldset>
            <fieldset className="profile-group"><legend>가구·주거</legend><div className="form-grid">
              <label>가구원 수(명)<input min="1" type="number" value={profile.householdSize ?? ""} onChange={(event) => update("householdSize", optionalNumber(event.target.value))} /></label>
              <label>가구 형태<select value={profile.householdType ?? ""} onChange={(event) => update("householdType", event.target.value || null)}>
                <option value="">선택하지 않음</option>
                {HOUSEHOLD_TYPE_OPTIONS.map((option) => <option value={option.value} key={option.value}>{option.label}</option>)}
              </select></label>
              <label>주거 형태<select value={profile.housingType ?? ""} onChange={(event) => update("housingType", event.target.value || null)}>
                <option value="">선택하지 않음</option>
                {HOUSING_TYPE_OPTIONS.map((option) => <option value={option.value} key={option.value}>{option.label}</option>)}
              </select></label>
              <label>주택 보유<select value={profile.homeOwnership ?? ""} onChange={(event) => update("homeOwnership", optionalSelection<HomeOwnership>(event.target.value))}>
                <option value="">선택하지 않음</option>
                {HOME_OWNERSHIP_OPTIONS.map((option) => <option value={option.value} key={option.value}>{option.label}</option>)}
              </select></label>
              <label>보유 자산(원)<input min="0" type="number" value={profile.asset ?? ""} onChange={(event) => update("asset", optionalNumber(event.target.value))} /></label>
              <label>혼인 상태<select value={profile.maritalStatus ?? ""} onChange={(event) => update("maritalStatus", optionalSelection<MaritalStatus>(event.target.value))}>
                <option value="">선택하지 않음</option>
                {MARITAL_STATUS_OPTIONS.map((option) => <option value={option.value} key={option.value}>{option.label}</option>)}
              </select></label>
              <label>자녀 수(명)<input min="0" type="number" value={profile.childrenCount ?? ""} onChange={(event) => update("childrenCount", optionalNumber(event.target.value))} /></label>
            </div></fieldset>
            <fieldset className="profile-group"><legend>사업 정보</legend><div className="form-grid">
              <label>사업 상태<select value={profile.businessStatus ?? ""} onChange={(event) => update("businessStatus", optionalSelection<BusinessStatus>(event.target.value))}>
                <option value="">선택하지 않음</option>
                {BUSINESS_STATUS_OPTIONS.map((option) => <option value={option.value} key={option.value}>{option.label}</option>)}
              </select></label>
              <label>사업 기간(개월)<input min="0" type="number" value={profile.businessAgeMonths ?? ""} onChange={(event) => update("businessAgeMonths", optionalNumber(event.target.value))} /></label>
              <label>월 사업 매출(원)<input min="0" type="number" value={profile.businessMonthlyRevenue ?? ""} onChange={(event) => update("businessMonthlyRevenue", optionalNumber(event.target.value))} /></label>
            </div></fieldset>
          </section>
        )}

        </fieldset>
        <div className="form-actions">
          <button className="primary" type="submit" disabled={submitting || sessionExpired}>{submitting ? "저장 중…" : "프로필 저장"}</button>
          {authenticated && !sessionExpired ? <Link className="secondary-link" href="/analysis">자격 분석으로</Link> : <Link className="secondary-link" href="/auth?next=/profile">로그인하기</Link>}
        </div>
        {message && <p role={saved ? "status" : "alert"} className={saved ? "saved-message profile-message" : "error profile-message"}>{message}</p>}
        <p className="privacy-note">입력한 정보는 맞춤 분석을 위해 저장되며, 소득·자산의 원문은 분석 기록에 남기지 않습니다.</p>
      </form>}
      {loadState === "ready" && authenticated && <section className="profile-account-settings" aria-labelledby="profile-account-title">
        <h2 id="profile-account-title">계정 설정</h2>
        <div className="profile-account-actions">
          <Link className="secondary-link" href="/profile/email">로그인 이메일 변경 →</Link>
          <Link className="secondary-link" href="/profile/password">비밀번호 변경 →</Link>
        </div>
      </section>}
      {loadState === "ready" && authenticated && <div className="profile-withdrawal"><Link href="/profile/withdraw">회원탈퇴</Link></div>}
    </main>
  );
}

