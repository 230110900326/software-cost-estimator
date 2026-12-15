export default {
  fetch(request, env) {
    const url = new URL(request.url);
    if (url.hostname === "www.wangdada.site") {
      return Response.redirect("https://wangdada.site" + url.pathname + url.search, 308);
    }
    return env.ASSETS.fetch(request);
  },
};
