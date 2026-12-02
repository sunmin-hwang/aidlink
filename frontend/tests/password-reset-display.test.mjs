import assert from "node:assert/strict";
import { test } from "node:test";
import { passwordResetIssue } from "../src/lib/password-reset-display.ts";

test("reset feedback points to the field to correct without loosening the password boundary", () => {
  assert.equal(passwordResetIssue("short", "short").field, "password");
  assert.equal(passwordResetIssue("12345678", "87654321").field, "confirmation");
  assert.equal(passwordResetIssue("12345678", "12345678"), null);
});
test("multibyte passwords keep the 72-byte boundary", () => {
  assert.equal(passwordResetIssue("가".repeat(24), "가".repeat(24)), null);
  assert.equal(passwordResetIssue("가".repeat(25), "가".repeat(25)).field, "password");
  assert.equal(passwordResetIssue("a".repeat(73), "a".repeat(73)).field, "password");
});
