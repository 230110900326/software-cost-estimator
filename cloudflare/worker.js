export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.hostname === "www.wangdada.site") {
      return Response.redirect("https://wangdada.site" + url.pathname + url.search, 308);
    }
    if (url.pathname === "/") {
      return new Response(null, { status: 302, headers: {
        "Location": "https://wangdada.site/v/assessment-workspace-20261216",
        "Cache-Control": "no-store, no-cache, must-revalidate",
      } });
    }
    if (url.pathname.startsWith("/v/")) {
      const response = await env.ASSETS.fetch(request);
      const html = (await response.text()).replaceAll("./assets/", "/assets/")
        .replaceAll("./softcost-mark.png", "/softcost-mark.png");
      const headers = new Headers(response.headers);
      headers.set("Content-Type", "text/html; charset=utf-8");
      headers.set("Cache-Control", "no-store, no-cache, must-revalidate");
      return new Response(html, { status: response.status, headers });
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
