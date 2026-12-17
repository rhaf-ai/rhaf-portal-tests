# Controlled HTTP MCP server

A Quarkus fixture that is a real HTTP MCP target for gateway, operator and
client tests. It uses synthetic state and needs no RHAF services, cluster, Saci
backend or model provider. A passing fixture test does not prove RHAF product
behavior.

## Quick start

From the repository root, with JDK 21 and Maven 3.9 or later:

```sh
mvn verify
java -jar fixtures/fixture-quarkus-mcp-server/target/quarkus-app/quarkus-run.jar
curl --fail-with-body http://127.0.0.1:8181/health
```

The MCP endpoint is `http://127.0.0.1:8181/mcp`.

## Build or deploy an image

From the repository root, run the command for your target environment.

```sh
make -C fixtures/fixture-quarkus-mcp-server image-local
make -C fixtures/fixture-quarkus-mcp-server dev-minikube
make -C fixtures/fixture-quarkus-mcp-server dev-openshift-local
```

Cluster deployments use the synthetic bearer token `fixture-foobar` by
default. See the [start guide](../../docs/guides/start-the-quarkus-fixture.md)
for prerequisites, token overrides, endpoint checks and cleanup.

## Documentation

| Goal | Page |
| --- | --- |
| Run locally or deploy to Minikube or OpenShift, then connect a client | [Start the Quarkus MCP fixture](../../docs/guides/start-the-quarkus-fixture.md) |
| Look up tools, controls, limits and Make targets | [Quarkus MCP fixture reference](../../docs/reference/fixture-quarkus-mcp-api.md) |
| Add a tool | [Add a fixture tool](../../docs/guides/add-a-fixture-tool.md) |
| Use it in a Core integration test | [Add a Core integration test](../../docs/guides/add-a-core-integration-test.md) |
| Understand why it records calls | [Why fixtures keep their own records](../../docs/explanation/why-fixtures-and-observations.md) |
