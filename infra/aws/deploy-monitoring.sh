#!/usr/bin/env bash
set -euo pipefail
cd "${AIDLINK_DEPLOY_ROOT:-/opt/aidlink}"
# New installations keep all manually managed server values in .env.aws.
# Preserve older installations until their operator migrates the settings.
monitoring_env=.env.aws
if [[ -f .env.aws ]] && grep -Eq '^[[:space:]]*AIDLINK_MONITORING_ENABLED[[:space:]]*=' .env.aws; then
  monitoring_enabled=$(sed -n 's/^[[:space:]]*AIDLINK_MONITORING_ENABLED[[:space:]]*=[[:space:]]*//p' .env.aws | tail -n 1)
  monitoring_enabled=${monitoring_enabled%%#*}
  monitoring_enabled=${monitoring_enabled//[[:space:]]/}
  monitoring_enabled=${monitoring_enabled//\"/}
  monitoring_enabled=${monitoring_enabled//\'/}
  case "$monitoring_enabled" in
    true) ;;
    false)
      echo 'Monitoring skipped: AIDLINK_MONITORING_ENABLED=false (existing containers are not stopped).'
      exit 0
      ;;
    *) echo 'Set AIDLINK_MONITORING_ENABLED to true or false in .env.aws.' >&2; exit 1 ;;
  esac
elif [[ -f .env.monitoring ]]; then
  monitoring_env=.env.monitoring
  echo 'Using legacy .env.monitoring; new installations should use .env.aws.'
else
  echo 'Monitoring skipped: enable it in .env.aws to configure a new installation.'
  exit 0
fi
compose() { docker compose --env-file "$monitoring_env" -f docker-compose.aws-monitoring.yml "$@"; }
umask 077
exec 9>.monitoring-deploy.lock
flock -w 300 9
# Resolve JSON log paths again after app replacement; keep the generated file private.
targets=$(mktemp .env.monitoring-targets.XXXXXX)
trap 'rm -f "$targets"' EXIT
for service in backend frontend caddy; do
  log_path=$(docker inspect -f '{{.LogPath}}' "aidlink-aws-${service}-1")
  [[ "$log_path" == /var/lib/docker/containers/*/*-json.log ]] || {
    echo "Expected a Docker JSON log path for $service" >&2
    exit 1
  }
  printf '%s_LOG_PATH=%s\n' "${service^^}" "$log_path" >>"$targets"
done
mv "$targets" .env.monitoring-targets
compose config --quiet
config_hash=$({
  sha256sum docker-compose.aws-monitoring.yml
  find infra/monitoring/aws -type f -print0 | sort -z | xargs -0 sha256sum
} | sha256sum | cut -d ' ' -f 1)
# Bind-mounted configuration changes do not themselves trigger Compose recreation.
if [[ ! -f .monitoring-config.sha256 ]] || [[ "$(cat .monitoring-config.sha256)" != "$config_hash" ]]; then
  compose up -d --no-build --force-recreate
else
  compose up -d --no-build
fi
for attempt in $(seq 1 45); do
  if curl --max-time 3 -fsS http://127.0.0.1:19090/-/ready >/dev/null \
    && curl --max-time 3 -fsS http://127.0.0.1:13002/api/health >/dev/null \
    && curl --max-time 3 -fsS http://127.0.0.1:13100/ready >/dev/null \
    && [[ "$(docker inspect -f '{{.State.Running}}' aidlink-monitoring-alloy-1)" == true ]]; then
    printf '%s\n' "$config_hash" >.monitoring-config.sha256
    echo 'Monitoring ready. Grafana is available only through SSH forwarding.'
    exit 0
  fi
  sleep 4
done
echo 'Monitoring readiness failed. Inspect monitoring logs; application images were not rolled back.' >&2
exit 1
