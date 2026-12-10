# ClamAV for the processing namespace (#92), rebuilt into GHCR (the only trusted registry, .trivy/data) and scanned
# by the Processing images workflow. The clamav user moves above UID 10000 (Trivy KSV-0020/0021); the Kubernetes
# manifest runs freshclam and clamd directly as that user, without the image's root /init.
FROM clamav/clamav-debian:1.5.5@sha256:5d5e5c417136d53eb326985c8cb7b39427e8cd70f1d8d1ab039622d80322e7cf

ARG APT_UPGRADE_EPOCH=2026-12-10
RUN apt-get update \
    && DEBIAN_FRONTEND=noninteractive apt-get -y upgrade \
    && rm -rf /var/lib/apt/lists/* \
    && groupmod -g 10100 clamav \
    && usermod -u 10100 -g 10100 clamav \
    && chown -R 10100:10100 /var/lib/clamav /var/log/clamav

USER 10100:10100

# For docker run/compose; Kubernetes uses its own probes (clamdscan --ping against /etc/clamav-config).
HEALTHCHECK --interval=30s --timeout=10s --start-period=180s --retries=3 CMD clamdscan --ping 1 || exit 1
