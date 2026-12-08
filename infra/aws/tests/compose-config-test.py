"""Render example deployment settings without starting containers or touching a DB."""
import json
import os
from pathlib import Path
import subprocess
import tempfile


repo = Path(__file__).resolve().parents[3]
env = {key: value for key, value in os.environ.items()
       if not key.startswith("AIDLINK_") and key != "GRAFANA_ADMIN_PASSWORD"}
env.update(AIDLINK_BACKEND_IMAGE="example/backend:check",
           AIDLINK_FRONTEND_IMAGE="example/frontend:check")

with tempfile.TemporaryDirectory(prefix="aidlink-compose-check-") as directory:
    root = Path(directory)
    example = (repo / ".env.aws.example").read_text(encoding="utf-8")
    env_file = root / ".env.aws"
    env_file.write_text(example, encoding="utf-8")
    (root / ".env.monitoring-targets").write_text(
        "BACKEND_LOG_PATH=/var/lib/docker/containers/check/backend-json.log\n"
        "FRONTEND_LOG_PATH=/var/lib/docker/containers/check/frontend-json.log\n"
        "CADDY_LOG_PATH=/var/lib/docker/containers/check/caddy-json.log\n",
        encoding="utf-8")

    def render(filename):
        return subprocess.run(
            ["docker", "compose", "--project-directory", str(root),
             "--env-file", str(env_file), "-f", str(repo / filename),
             "config", "--format", "json"],
            env=env, capture_output=True, text=True, encoding="utf-8")

    def config(filename):
        result = render(filename)
        if result.returncode:
            raise AssertionError(f"Compose rejected the test settings for {filename}")
        return json.loads(result.stdout)

    lean = config("docker-compose.aws-lean.yml")
    backend = lean["services"]["backend"]["environment"]
    assert str(backend["AIDLINK_BOOTSTRAP_ADMIN_ENABLED"]).lower() == "false"
    assert str(backend["AIDLINK_REGISTRATION_ENABLED"]).lower() == "false"
    assert str(backend["AIDLINK_GOV24_SCHEDULING_ENABLED"]).lower() == "true"
    assert backend["AIDLINK_ACCOUNT_PUBLIC_BASE_URL"] == "https://aidlink.example.com"
    assert lean["services"]["frontend"]["environment"]["NEXT_PUBLIC_API_BASE_URL"] == ""
    assert lean["services"]["backend"]["platform"] == "linux/arm64"
    assert int(lean["services"]["backend"]["mem_limit"]) == 640 * 1024 ** 2
    assert int(lean["services"]["backend"]["memswap_limit"]) == (640 + 512) * 1024 ** 2

    # Collection defaults on even when the flag is omitted, with an explicit off switch.
    flag = "AIDLINK_GOV24_SCHEDULING_ENABLED=true"
    env_file.write_text(example.replace(flag + "\n", ""), encoding="utf-8")
    assert str(config("docker-compose.aws-lean.yml")["services"]["backend"]["environment"]
               ["AIDLINK_GOV24_SCHEDULING_ENABLED"]).lower() == "true"
    env_file.write_text(example.replace(flag, "AIDLINK_GOV24_SCHEDULING_ENABLED=false"), encoding="utf-8")
    assert str(config("docker-compose.aws-lean.yml")["services"]["backend"]["environment"]
               ["AIDLINK_GOV24_SCHEDULING_ENABLED"]).lower() == "false"
    env_file.write_text(example, encoding="utf-8")

    assert render("docker-compose.aws-monitoring.yml").returncode != 0, \
        "Monitoring must reject an empty admin password"

    # dotenv quoting must preserve literal dollars/hash, without shell evaluation.
    edited = example.replace("AIDLINK_BOOTSTRAP_ADMIN_ENABLED=false",
                             "AIDLINK_BOOTSTRAP_ADMIN_ENABLED=true")
    edited = edited.replace("'REPLACE_WITH_YOUR_NEW_RDS_PASSWORD'", "'check$#value'")
    edited = edited.replace("GRAFANA_ADMIN_PASSWORD=", "GRAFANA_ADMIN_PASSWORD='check$#grafana'")
    env_file.write_text(edited, encoding="utf-8")
    backend = config("docker-compose.aws-lean.yml")["services"]["backend"]["environment"]
    assert str(backend["AIDLINK_BOOTSTRAP_ADMIN_ENABLED"]).lower() == "true"
    # `compose config` doubles dollars in its reusable rendered output.
    # https://github.com/docker/compose/blob/main/cmd/compose/config.go
    assert backend["AIDLINK_DB_PASSWORD"].replace("$$", "$") == "check$#value"
    grafana = config("docker-compose.aws-monitoring.yml")["services"]["grafana"]
    assert grafana["environment"]["GF_SECURITY_ADMIN_PASSWORD"].replace("$$", "$") == "check$#grafana"
    assert grafana["ports"][0]["host_ip"] == "127.0.0.1"

print("PASS: Compose defaults, bootstrap opt-in, required Grafana password, literal secrets, private port")
