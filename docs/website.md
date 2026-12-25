# Storywire website

The [site directory](../site/) contains the complete static website. Preview
it from the repository root with `python3 -m http.server 8000 --bind 127.0.0.1 --directory site`
and open http://127.0.0.1:8000/. No build step is required.

Before launch, check both store listings against the published package
and review the [privacy policy](../site/privacy.html) against the release.
Refresh the icon and screenshots from [brand](brand/) and [screenshots](screenshots/)
when the app changes. Both pages follow the system color preference. Keep the
`-dark` suffix on dark assets and omit `-light` on light assets.

## Publish with GitHub Pages

1. In repository Settings → Pages, select GitHub Actions as the source.
2. Run [Publish Storywire website](../.github/workflows/site.yml) on main.
   Repeat this step to publish updates.
3. Follow GitHub’s [custom domain guide](https://docs.github.com/en/pages/configuring-a-custom-domain-for-your-github-pages-site/managing-a-custom-domain-for-your-github-pages-site)
   to configure `storywire.app` in Pages and point the apex DNS records
   at GitHub Pages. Enable Enforce HTTPS when the certificate is ready.
4. Check https://storywire.app/ and https://storywire.app/privacy.html.
