import test from "node:test";
import assert from "node:assert/strict";
import worker from "./worker.js";

const description = "Users can create accounts and then search the account list.";
const items = [
  { name: "Create account (EI)", category: "EI", confidence: 0.94, basis: "Creates an account", evidence: "create accounts" },
  { name: "Search accounts", category: "EQ", confidence: 0.92, basis: "Independent search", evidence: "search the account list" },
];

function request(body = { description }, token = "test-token", method = "POST") {
  return new Request("https://example.test/_ai/decompose", {
    method,
    headers: token ? { "X-AI-Service-Token": token } : {},
    ...(method === "POST" ? { body: JSON.stringify(body) } : {}),
  });
}

function environment(response = JSON.stringify({ items })) {
  return {
    AI_SERVICE_TOKEN: "test-token",
    AI: { run: async () => ({ response }) },
  };
}

test("requires a configured token before invoking AI", async () => {
  const env = environment();
  delete env.AI_SERVICE_TOKEN;
  env.AI.run = () => assert.fail("AI must not run without a configured token");
  assert.equal((await worker.fetch(request(), env)).status, 503);
});

test("rejects unauthorized requests and unsupported methods before invoking AI", async () => {
  const env = environment();
  env.AI.run = () => assert.fail("AI must not run for rejected requests");
  for (const token of [null, "wrong"]) {
    assert.equal((await worker.fetch(request({ description }, token), env)).status, 403);
  }
  assert.equal((await worker.fetch(request(undefined, "test-token", "GET"), env)).status, 405);
});

test("rejects malformed, missing, and oversized input", async () => {
  const env = environment();
  env.AI.run = () => assert.fail("AI must not run for invalid input");
  for (const body of [null, [], {}, { description: 1 }, { description: "a".repeat(1801) }]) {
    assert.equal((await worker.fetch(request(body), env)).status, 400);
  }
  assert.equal((await worker.fetch(request({ extra: "a".repeat(16385) }), env)).status, 413);
  const malformed = new Request("https://example.test/_ai/decompose", {
    method: "POST", headers: { "X-AI-Service-Token": "test-token" }, body: "{",
  });
  assert.equal((await worker.fetch(malformed, env)).status, 400);
});

test("uses the configured model and retains original evidence", async () => {
  const env = environment();
  env.AI_MODEL = "test-model";
  env.AI.run = async (model, input) => {
    assert.equal(model, "test-model");
    assert.ok(input.messages[1].content.includes(description));
    return { response: "```json\n" + JSON.stringify({ items }) + "\n```" };
  };
  const response = await worker.fetch(request(), env);
  assert.equal(response.status, 200);
  assert.equal(response.headers.get("Cache-Control"), "no-store");
  const result = await response.json();
  assert.equal(result.model, "test-model");
  assert.equal(result.suggestions[0].name, "Create account");
  assert.equal(result.suggestions[1].evidence, items[1].evidence);
});

test("rejects an entire group if any item is invalid instead of silently dropping it", async () => {
  const invalidGroups = [
    [...items, { ...items[0], name: "Invented", evidence: "delete accounts" }],
    [...items, { ...items[0], name: "Invalid", category: "OTHER" }],
    [...items, { ...items[0], name: "Invalid", confidence: "0.99" }],
    [...items, { ...items[0], name: "Invalid", confidence: null }],
    [...items, { ...items[0], name: "Invalid", basis: "" }],
    [...items, { ...items[0], name: "Invalid", evidence: "" }],
    [...items, { ...items[0], name: "a".repeat(81) }],
    [...items, items[0]],
    Array.from({ length: 5 }, (_, index) => ({ ...items[0], name: "Item " + index })),
    [], null,
  ];
  for (const group of invalidGroups) {
    assert.equal((await worker.fetch(request(), environment(JSON.stringify({ items: group })))).status, 502);
  }
});

test("supports choices responses and handles provider failures without leaking details", async () => {
  const env = environment();
  env.AI.run = async () => ({ choices: [{ message: { content: JSON.stringify({ items }) } }] });
  assert.equal((await worker.fetch(request(), env)).status, 200);
  env.AI.run = async () => { throw new Error("private upstream detail"); };
  const failed = await worker.fetch(request(), env);
  assert.equal(failed.status, 502);
  assert.deepEqual(await failed.json(), { error: "workers_ai_failed" });
  assert.equal((await worker.fetch(request(), environment("not JSON"))).status, 502);
});

test("keeps static assets accessible without AI configuration", async () => {
  const response = await worker.fetch(new Request("https://example.test/assets/app.js"), {
    ASSETS: { fetch: async () => new Response("asset") },
  });
  assert.equal(await response.text(), "asset");
});

test("serves the built branded app at the versioned workspace route", async () => {
  const response = await worker.fetch(new Request("https://example.test/v/assessment-workspace"), {
    ASSETS: { fetch: async (request) => {
      assert.equal(new URL(request.url).pathname, "/v/assessment-workspace");
      return new Response('<title>SoftCost · 软件造价评估平台</title><link rel="icon" href="./softcost-mark.png"><script src="./assets/app.js"></script>', {
        headers: { "Content-Type": "text/html" },
      });
    } },
  });
  const html = await response.text();
  assert.equal(response.status, 200);
  assert.match(html, /SoftCost · 软件造价评估平台/);
  assert.match(html, /href="\/softcost-mark\.png"/);
  assert.match(html, /src="\/assets\/app\.js"/);
  assert.equal(response.headers.get("Cache-Control"), "no-store, no-cache, must-revalidate");
});

const identificationInput = [
  { id: "F-0001", moduleName: "Accounts", name: "Account query", description: "Users can search existing accounts by name." },
  { id: "F-0002", moduleName: "Accounts", name: "Account creation", description: "Users create a new account and save it." },
];

const identificationItems = [
  { id: "F-0001", category: "EQ", businessMeaning: "Search existing accounts", basis: "No derived data", evidence: "search existing accounts", confidence: 0.94, uncertainty: "" },
  { id: "F-0002", category: "EI", businessMeaning: "Create and store an account", basis: "Maintains account data", evidence: "create a new account", confidence: 0.91, uncertainty: "Confirm whether an ILF is counted separately" },
];

function identificationRequest(features = identificationInput, token = "test-token", method = "POST") {
  return new Request("https://example.test/_ai/identify", {
    method,
    headers: token ? { "X-AI-Service-Token": token } : {},
    ...(method === "POST" ? { body: JSON.stringify({ features }) } : {}),
  });
}

test("identifies a batch with strict one-to-one evidence validation", async () => {
  const env = environment(JSON.stringify({ items: identificationItems }));
  env.AI_MODEL = "identify-model";
  env.AI.run = async (model, input) => {
    assert.equal(model, "identify-model");
    assert.ok(input.messages[1].content.includes("F-0002"));
    return { response: "```json\n" + JSON.stringify({ items: identificationItems }) + "\n```" };
  };
  const response = await worker.fetch(identificationRequest(), env);
  assert.equal(response.status, 200);
  const body = await response.json();
  assert.equal(body.model, "identify-model");
  assert.equal(body.suggestions[0].category, "EQ");
  assert.equal(body.suggestions[1].uncertainty, identificationItems[1].uncertainty);
});

test("keeps valid identification items when another item in the batch is invalid", async () => {
  const invalidSeconds = [
    { ...identificationItems[1], evidence: "invented evidence" },
    { ...identificationItems[1], id: "missing" },
    { ...identificationItems[1], category: "OTHER" },
    { ...identificationItems[1], businessMeaning: "" },
    { ...identificationItems[1], basis: "" },
    { ...identificationItems[1], confidence: 1.1 },
  ];
  for (const bad of invalidSeconds) {
    const response = await worker.fetch(identificationRequest(), environment(JSON.stringify({ items: [identificationItems[0], bad] })));
    assert.equal(response.status, 200);
    const body = await response.json();
    assert.equal(body.suggestions.length, 1);
    assert.equal(body.suggestions[0].id, "F-0001");
    assert.equal(body.partial, true);
  }
  const duplicate = await worker.fetch(identificationRequest(), environment(JSON.stringify({ items: [identificationItems[0], identificationItems[0]] })));
  assert.equal(duplicate.status, 200);
  assert.equal((await duplicate.json()).suggestions.length, 1);
  const onlyInvalid = await worker.fetch(identificationRequest(), environment(JSON.stringify({ items: [{ ...identificationItems[0], evidence: "invented" }] })));
  assert.equal(onlyInvalid.status, 502);
});

test("accepts numeric confidence strings and normalized verbatim evidence", async () => {
  const normalized = [
    { ...identificationItems[0], confidence: "0.94", evidence: "SEARCH  existing accounts" },
    identificationItems[1],
  ];
  const response = await worker.fetch(identificationRequest(), environment(JSON.stringify({ items: normalized })));
  assert.equal(response.status, 200);
  const body = await response.json();
  assert.equal(body.suggestions.length, 2);
  assert.equal(body.suggestions[0].confidence, 0.94);
  assert.equal(body.partial, false);
});

test("retries an invalid identification response once without JSON mode", async () => {
  const env = environment();
  let calls = 0;
  env.AI.run = async (model, input) => {
    calls++;
    if (calls === 1) {
      assert.deepEqual(input.response_format, { type: "json_object" });
      return { response: "not JSON" };
    }
    assert.equal(input.response_format, undefined);
    return { response: JSON.stringify({ items: identificationItems }) };
  };
  const response = await worker.fetch(identificationRequest(), env);
  assert.equal(response.status, 200);
  assert.equal(calls, 2);
  assert.equal((await response.json()).suggestions.length, 2);
});

test("re-identifies only missing items after a partial batch response", async () => {
  const env = environment();
  let calls = 0;
  env.AI.run = async (model, input) => {
    calls++;
    if (calls === 1) return { response: JSON.stringify({ items: [identificationItems[0]] }) };
    assert.ok(input.messages[1].content.includes("F-0002"));
    assert.ok(!input.messages[1].content.includes("F-0001"));
    return { response: JSON.stringify({ items: [identificationItems[1]] }) };
  };
  const response = await worker.fetch(identificationRequest(), env);
  assert.equal(response.status, 200);
  const body = await response.json();
  assert.equal(calls, 2);
  assert.equal(body.suggestions.length, 2);
  assert.equal(body.partial, false);
});

test("validates identification request shape, size, method and token", async () => {
  const env = environment(JSON.stringify({ items: identificationItems }));
  env.AI.run = () => assert.fail("AI must not run for invalid identification requests");
  assert.equal((await worker.fetch(identificationRequest(identificationInput, "wrong"), env)).status, 403);
  assert.equal((await worker.fetch(identificationRequest(identificationInput, "test-token", "GET"), env)).status, 405);
  assert.equal((await worker.fetch(identificationRequest([], "test-token"), env)).status, 400);
  assert.equal((await worker.fetch(identificationRequest(Array.from({ length: 9 }, (_, index) => ({ ...identificationInput[0], id: `F-${index}` })), "test-token"), env)).status, 400);
  const tooLarge = new Request("https://example.test/_ai/identify", {
    method: "POST", headers: { "X-AI-Service-Token": "test-token" }, body: JSON.stringify({ features: identificationInput, padding: "a".repeat(33000) }),
  });
  assert.equal((await worker.fetch(tooLarge, env)).status, 413);
});

test("injects human-confirmed examples into the decompose prompt as references only", async () => {
  const env = environment();
  let seen;
  env.AI.run = async (model, input) => {
    seen = input.messages[1].content;
    return { response: JSON.stringify({ items })};
  };
  const response = await worker.fetch(request({
    description,
    examples: [{ description: "Users can create accounts.", name: "Create account", category: "EI" }],
  }), env);
  assert.equal(response.status, 200);
  assert.ok(seen.includes("历史人工确认案例"));
  assert.ok(seen.includes("Create account"));
});
