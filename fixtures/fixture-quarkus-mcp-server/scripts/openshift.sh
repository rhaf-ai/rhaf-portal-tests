#!/usr/bin/env bash
set -euo pipefail

cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.."
context=$(oc config current-context)
project=$(oc --context "$context" project -q)
release=quarkus-mcp-server
image_path="${project:?Select an OpenShift project with oc project}/$release:${OPENSHIFT_IMAGE_TAG:-dev}"

case ${1:-} in
    push)
        registry=${OPENSHIFT_REGISTRY:-}
        if [[ -z $registry ]]; then
            registry=$(oc --context "$context" get route default-route -n openshift-image-registry \
                -o jsonpath='{.spec.host}') || registry=
        fi
        registry=${registry:?Set OPENSHIFT_REGISTRY to the existing registry host}
        tls_verify=${OPENSHIFT_TLS_VERIFY:-auto}
        case $tls_verify in
            auto)
                case $registry in
                    *.apps-crc.testing) tls_verify=false ;;
                    *) tls_verify=true ;;
                esac
                ;;
            true|false) ;;
            *)
                printf 'OPENSHIFT_TLS_VERIFY must be auto, true, or false.\n' >&2
                exit 2
                ;;
        esac

        auth_dir=$(mktemp -d)
        trap 'rm -f -- "$auth_dir/auth.json"; rmdir -- "$auth_dir"' EXIT
        oc --context "$context" whoami -t | podman login --authfile "$auth_dir/auth.json" \
            --tls-verify="$tls_verify" --username openshift --password-stdin "$registry"
        podman push --authfile "$auth_dir/auth.json" --tls-verify="$tls_verify" \
            "${LOCAL_IMAGE:-localhost/rhaf-test-mcp-server:local}" "docker://$registry/$image_path"
        ;;
    deploy)
        host=${INGRESS_HOST:-}
        if [[ -z $host ]]; then
            domain=$(oc --context "$context" get ingress.config.openshift.io cluster \
                -o jsonpath='{.spec.domain}')
            host="$release-$project.${domain:?Set INGRESS_HOST to a hostname under the cluster apps domain}"
        fi
        auth_args=()
        if [[ -v FIXTURE_AUTH_TOKEN ]]; then
            auth_args=(--set-literal "fixtureAuthToken=$FIXTURE_AUTH_TOKEN")
        fi
        helm upgrade --install "$release" chart --kube-context "$context" --namespace "$project" --wait \
            --set-string image="image-registry.openshift-image-registry.svc:5000/$image_path" \
            --set ingress.enabled=true --set-string ingress.className=openshift-default \
            --set-string ingress.host="$host" "${auth_args[@]}"
        printf 'MCP endpoint: https://%s/mcp\n' "$host"
        ;;
    *)
        printf 'Usage: %s {push|deploy}\n' "$0" >&2
        exit 2
        ;;
esac
