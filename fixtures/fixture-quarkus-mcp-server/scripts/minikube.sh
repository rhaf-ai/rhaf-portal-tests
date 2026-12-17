#!/usr/bin/env bash
set -euo pipefail

cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.."
profile=${MINIKUBE_PROFILE:-minikube}
image=${LOCAL_IMAGE:-localhost/rhaf-test-mcp-server:local}
release=quarkus-mcp-server

case ${1:-} in
    load)
        podman save --format docker-archive "$image" | minikube -p "$profile" image load -
        ;;
    deploy)
        host=${INGRESS_HOST:-}
        if [[ -z $host ]]; then
            ip=$(minikube -p "$profile" ip)
            host="$release.${ip:?Minikube did not return an IP address}.nip.io"
        fi
        auth_args=()
        if [[ -v FIXTURE_AUTH_TOKEN ]]; then
            auth_args=(--set-literal "fixtureAuthToken=$FIXTURE_AUTH_TOKEN")
        fi
        helm upgrade --install "$release" chart --kube-context "$profile" --wait \
            --set-string image="$image" --set imagePullPolicy=Never \
            --set ingress.enabled=true --set-string ingress.className=nginx \
            --set-string ingress.host="$host" "${auth_args[@]}"
        printf 'MCP endpoint: https://%s/mcp\n' "$host"
        ;;
    *)
        printf 'Usage: %s {load|deploy}\n' "$0" >&2
        exit 2
        ;;
esac
