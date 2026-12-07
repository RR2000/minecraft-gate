Compile-only stand-ins for the few Floodgate 2.2 API types minecraft-gate uses, and the Cumulus 1.1 form types it bundles
(same packages, names and signatures as
Floodgate 2.2.5 and the Geyser `common` module it bundles). They are never packaged: at run time the classes come from
the Floodgate plugin on the proxy. CI and the release compile against the real pinned jar instead
(`-PfloodgateJar=...`, SHA256 checked), so a signature that drifts fails the build. Local builds use these because
download.geysermc.org may not be reachable.
