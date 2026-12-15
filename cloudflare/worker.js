export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.hostname === "www.wangdada.site") {
      return Response.redirect("https://wangdada.site" + url.pathname + url.search, 308);
    }
    if (url.pathname === "/") {
      return new Response(null, { status: 302, headers: {
        "Location": "https://wangdada.site/v/report-settings-20261215",
        "Cache-Control": "no-store, no-cache, must-revalidate",
      } });
    }
    if (url.pathname.startsWith("/v/")) {
      const html = `<!doctype html>
<html lang="zh-CN"><head><meta charset="UTF-8" /><meta name="viewport" content="width=device-width, initial-scale=1.0" />
<meta name="theme-color" content="#f5f7f6" /><title>软件造价评估工具</title>
<script type="module" crossorigin src="/assets/index-1AcYzLTF.js"></script>
<link rel="stylesheet" crossorigin href="/assets/index-DTgKqL7k.css" /></head>
<body><div id="app"></div></body></html>`;
      return new Response(html, { status: 200, headers: {
        "Content-Type": "text/html; charset=utf-8",
        "Cache-Control": "no-store, no-cache, must-revalidate",
      } });
    }
    const response = await env.ASSETS.fetch(request);
    if (url.pathname === "/index.html") {
      const headers = new Headers(response.headers);
      headers.set("Cache-Control", "no-store, no-cache, must-revalidate");
      headers.set("Clear-Site-Data", '"cache"');
      return new Response(response.body, { status: response.status, headers });
    }
    return response;
  },
};
