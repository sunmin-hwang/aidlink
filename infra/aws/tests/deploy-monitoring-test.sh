#!/usr/bin/env bash
# Exercise deployment decisions with command stubs; never start services or use a DB.
set -euo pipefail
repo_root=$(cd "$(dirname "$0")/../../.." && pwd)
test_root=$(mktemp -d)
trap 'rm -rf "$test_root"' EXIT
mkdir -p "$test_root/bin"
cat >"$test_root/bin/docker" <<'STUB'
#!/usr/bin/env bash
set -euo pipefail
printf '%s\n' "$*" >>"$AUDIT_CALLS"
case "$1" in
  inspect)
    if [[ "$3" == *LogPath* ]]; then
      printf '/var/lib/docker/containers/test/%s-json.log\n' "$4"
    else
      echo true
    fi
    ;;
  compose) ;;
  *) exit 1 ;;
esac
STUB
cat >"$test_root/bin/curl" <<'STUB'
#!/usr/bin/env bash
exit 0
STUB
chmod +x "$test_root/bin/"*
export PATH="$test_root/bin:$PATH"

new_case() {
  case_root="$test_root/$1"
  mkdir -p "$case_root/infra/monitoring/aws"
  printf 'test\n' >"$case_root/docker-compose.aws-monitoring.yml"
  printf 'test\n' >"$case_root/infra/monitoring/aws/config.alloy"
  export AIDLINK_DEPLOY_ROOT="$case_root" AUDIT_CALLS="$case_root/calls"
  : >"$AUDIT_CALLS"
}
run_script() { bash "$repo_root/infra/aws/deploy-monitoring.sh" >"$case_root/result" 2>&1; }

new_case absent
run_script
[[ ! -s "$AUDIT_CALLS" ]]

new_case disabled
printf 'AIDLINK_MONITORING_ENABLED=false\n' >"$case_root/.env.aws"
printf 'GRAFANA_ADMIN_PASSWORD=test-only\n' >"$case_root/.env.monitoring"
run_script
[[ ! -s "$AUDIT_CALLS" ]]
[[ -f "$case_root/.env.monitoring" ]]

new_case unified
printf 'AIDLINK_MONITORING_ENABLED=true\nGRAFANA_ADMIN_PASSWORD=test-only\n' >"$case_root/.env.aws"
printf 'GRAFANA_ADMIN_PASSWORD=legacy-test-only\n' >"$case_root/.env.monitoring"
run_script
grep -q 'compose --env-file .env.aws ' "$AUDIT_CALLS"
! grep -q 'compose --env-file .env.monitoring ' "$AUDIT_CALLS"
[[ $(wc -l <"$case_root/.env.monitoring-targets") -eq 3 ]]
[[ $(stat -c %a "$case_root/.env.monitoring-targets") == 600 ]]
grep -q -- '--force-recreate' "$AUDIT_CALLS"
: >"$AUDIT_CALLS"
run_script
! grep -q -- '--force-recreate' "$AUDIT_CALLS"

new_case quoted_crlf
printf 'AIDLINK_MONITORING_ENABLED="true" # enabled\r\nGRAFANA_ADMIN_PASSWORD=test-only\r\n' >"$case_root/.env.aws"
run_script
grep -q 'compose --env-file .env.aws ' "$AUDIT_CALLS"

new_case invalid
printf 'AIDLINK_MONITORING_ENABLED=typo\n' >"$case_root/.env.aws"
if run_script; then echo 'Invalid monitoring flag was accepted' >&2; exit 1; fi
[[ ! -s "$AUDIT_CALLS" ]]

new_case legacy
printf 'AIDLINK_DOMAIN=example.test\n' >"$case_root/.env.aws"
printf 'GRAFANA_ADMIN_PASSWORD=test-only\n' >"$case_root/.env.monitoring"
run_script
grep -q 'compose --env-file .env.monitoring ' "$AUDIT_CALLS"
[[ -f "$case_root/.env.monitoring" ]]

echo 'PASS: 6 monitoring configuration cases; first/repeated deployment; private generated targets'
