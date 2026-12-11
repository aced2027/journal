import type { NextConfig } from "next";

/**
 * TradeNotBook — frontend static-export configuration.
 *
 * The backend now lives in the Spring Boot Java application; this Next.js
 * workspace only produces the static SPA bundle (`out/`) which is copied
 * into the server's `src/main/resources/static` and served same-origin,
 * so all relative `/api/*` fetches hit the Java REST layer directly.
 *
 * Security headers are applied by the Spring Boot server (see
 * SecurityHeadersFilter) — they cannot be emitted by a static bundle.
 */
const nextConfig: NextConfig = {
  output: "export",
  images: { unoptimized: true },
  typescript: { ignoreBuildErrors: true },
  reactStrictMode: false,
  devIndicators: false,
};

export default nextConfig;
