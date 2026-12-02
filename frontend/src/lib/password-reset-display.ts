export function passwordResetIssue(password: string, confirmation: string): { field: "password" | "confirmation"; message: string } | null {
  if (password.length < 8) return { field: "password", message: "비밀번호를 8자 이상 입력해 주세요." };
  if (new TextEncoder().encode(password).length > 72) return { field: "password", message: "비밀번호가 너무 깁니다. 더 짧게 입력해 주세요." };
  if (password !== confirmation) return { field: "confirmation", message: "새 비밀번호가 서로 일치하지 않습니다." };
  return null;
}
