# Start the Quarkus MCP fixture

Run the controlled HTTP MCP server locally or deploy it to a test cluster.

Use this fixture as a real MCP target for gateway, operator and client tests.
For the full API, see the [fixture reference](../reference/fixture-quarkus-mcp-api.md).

## Before you start

- For the JAR or a local image build, install JDK 21 and Maven 3.9 or later.
- For an image build, install GNU Make and Podman. To run the published image,
  you only need Podman.
- For Minikube, install Helm and start a profile with the Ingress addon enabled.
  For the default profile, run `minikube -p minikube addons enable ingress`.
- For OpenShift Local (CRC), install Helm and `oc`. Start CRC, log in with
  `oc login` and select a project where you can push images and deploy workloads.
  Check your project with `oc project -q`. Make sure the integrated registry
  has an external route. Check the default route with
  `oc get route default-route -n openshift-image-registry` or set
  `OPENSHIFT_REGISTRY` to an existing external registry host.
- Run the repository commands below from the repository root.

## Steps

### Start it from the JAR

1. Build the repository.

   ```sh
   mvn verify
   ```

   Maven runs the tests and packages the fixture.

2. Start the fixture. To use another port, add `-Dquarkus.http.port=8282`
   before `-jar`.

   ```sh
   java -jar fixtures/fixture-quarkus-mcp-server/target/quarkus-app/quarkus-run.jar
   ```

   Keep the whole `target/quarkus-app/` directory if you copy the fixture. The
   runner JAR needs the libraries next to it.

### Start it in a container

1. Package the fixture and build the local image.

   ```sh
   make -C fixtures/fixture-quarkus-mcp-server image-local
   ```

   Podman tags the image as `localhost/rhaf-test-mcp-server:local`.

2. Start the container.

   ```sh
   podman run --rm --name rhaf-test-mcp-server -p 127.0.0.1:8181:8181 \
     localhost/rhaf-test-mcp-server:local
   ```

   The fixture listens on `http://127.0.0.1:8181`. To start from the published
   image, skip the build and use
   `quay.io/rhaf-ai/rhaf-portal-tests-fixture-quarkus-mcp-server:latest` in
   the run command.

### Deploy to Minikube

1. Build, load and deploy the fixture to the selected profile.

   ```sh
   make -C fixtures/fixture-quarkus-mcp-server dev-minikube
   ```

   Helm waits for readiness. The command prints the HTTPS MCP endpoint.
   Set `MINIKUBE_PROFILE` to use another profile. Set `LOCAL_IMAGE` to a new
   tag when you want to roll out a rebuilt image.

### Deploy to OpenShift Local (CRC)

1. From the repository root, build, push and deploy the fixture to the current
   OpenShift project.

   ```sh
   make -C fixtures/fixture-quarkus-mcp-server dev-openshift-local
   ```

   Podman pushes the image to the external registry host. The pod pulls from
   the internal registry service. Helm waits for readiness, and the command
   prints the HTTPS MCP endpoint. Set `OPENSHIFT_IMAGE_TAG` to a new tag
   when you want to roll out a rebuilt image.

See the [Make target reference](../reference/fixture-quarkus-mcp-api.md#make-targets)
for separate build and deploy targets and the registry TLS settings.

### Set the cluster bearer token

The Helm chart defaults to `fixture-foobar`. Send it as a bearer token to
`/mcp` and `/control`. To use another synthetic token, set
`FIXTURE_AUTH_TOKEN` when you run a deploy target.

```sh
make -C fixtures/fixture-quarkus-mcp-server deploy-minikube FIXTURE_AUTH_TOKEN=another-fixture-token
```

Use the same variable with `deploy-openshift` or either build-and-deploy
target. When you call Helm directly, set
`--set-literal fixtureAuthToken=another-fixture-token`. Pass an empty value
to disable bearer authentication on an isolated test cluster.

### Require a bearer token for a local run

Set the token before startup. The setting survives a reset.

```sh
export FIXTURE_AUTH_TOKEN=synthetic-test-token
java -jar fixtures/fixture-quarkus-mcp-server/target/quarkus-app/quarkus-run.jar
```

For a container, add `-e FIXTURE_AUTH_TOKEN` to `podman run`. Use only synthetic
tokens. Send the token to `/mcp` and `/control`. `/health` stays public.

```sh
curl --fail-with-body -H "Authorization: Bearer ${FIXTURE_AUTH_TOKEN}" \
  http://127.0.0.1:8181/control/state
```

### Connect an MCP client

For a client that accepts an `mcpServers` setting:

```json
{
  "mcpServers": {
    "rhaf-fixture": {
      "type": "streamable-http",
      "url": "http://127.0.0.1:8181/mcp"
    }
  }
}
```

For a cluster deployment, use the HTTPS MCP endpoint that Make printed and
configure the client to trust the ingress certificate. With authentication on,
set the client's bearer header to the synthetic token.
When the gateway is the component under test, test discovery and calls through
the gateway.

### Reset between scenarios

```sh
curl --fail-with-body -X POST http://127.0.0.1:8181/control/reset
```

Reset clears state, call records and runtime settings. Complete outstanding
calls first. For a cluster deployment, use the ingress host with the same path.
If you set a token, send it in the `Authorization` header.

## Check that it worked

From a second terminal, check readiness and the fresh state.

```sh
base_url=http://127.0.0.1:8181
curl --fail-with-body "$base_url/health"
curl --fail-with-body "$base_url/control/state"
```

For a cluster deployment, set `base_url` to the printed endpoint without
`/mcp`, and trust the ingress certificate or pass its CA with `curl --cacert`.
Use this command to check state with the default cluster token. Replace the
token if you set a different one.

```sh
curl --fail-with-body -H 'Authorization: Bearer fixture-foobar' "$base_url/control/state"
```

Readiness returns HTTP 200. A fresh or reset fixture returns
`"callCount":0` from `/control/state`. In your MCP client, list tools and
check that `read_state` and `set_state` appear.

## If it fails

| Symptom | Cause | Fix |
| --- | --- | --- |
| `Address already in use` | Port 8181 is busy | Set `QUARKUS_HTTP_PORT` or `-Dquarkus.http.port`. |
| HTTP 401 | Token is set and the request has none | Send `Authorization: Bearer <token>`. |
| `quarkus-run.jar` is missing | The JAR has not been built | Run `mvn verify` from the repository root. |
| `ErrImageNeverPull` in Minikube | The image is missing from the selected profile | Run `image-minikube` with the same `MINIKUBE_PROFILE` and `LOCAL_IMAGE` as the deploy target. |
| `ImagePullBackOff` in OpenShift | The image is missing or the project lacks pull access | Run `oc get imagestreamtag quarkus-mcp-server:dev` or check the tag you selected. Verify the project's permissions. |
| The ingress host does not resolve | The host has no DNS entry | Set `INGRESS_HOST` to a host that resolves to the cluster ingress. On OpenShift, use a host under the cluster apps domain. |

## Clean up

Stop the local container with `podman stop rhaf-test-mcp-server`, or stop
the JAR with Ctrl+C. To remove the cluster deployment, run the command for
the environment that you used.

```sh
helm --kube-context minikube uninstall quarkus-mcp-server
helm uninstall quarkus-mcp-server --namespace "$(oc project -q)"
```

For a custom Minikube profile, use its context in the first command. For
OpenShift, select the same context and project that you used for deployment.

## Next

- [Inject a fault](../reference/fixture-quarkus-mcp-api.md#runtime-controls)
- [Try a fixture with Portal](try-a-fixture-with-portal.md)
- [Add a fixture tool](add-a-fixture-tool.md)
