export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.hostname === "www.wangdada.site") {
      return Response.redirect("https://wangdada.site" + url.pathname + url.search, 308);
    }
    const response = await env.ASSETS.fetch(request);
    if (url.pathname === "/" || url.pathname === "/index.html") {
      const headers = new Headers(response.headers);
      headers.set("Cache-Control", "no-store, no-cache, must-revalidate");
      headers.set("Clear-Site-Data", '"cache"');
      return new Response(response.body, { status: response.status, headers });
    }
    return response;
  },
};
