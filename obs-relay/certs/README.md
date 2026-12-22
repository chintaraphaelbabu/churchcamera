# Relay TLS certificate directory

Generated TLS material belongs on the machine running the relay and must not be committed. Set `TLS_PFX` and `TLS_PASSWORD` to a PKCS#12 file created by the operator. The relay disables HTTPS when either value is missing.

For local development, generate a self-signed certificate outside version control with a tool such as OpenSSL, then point `TLS_PFX` at the resulting file. Use a unique password and distribute the certificate only to trusted clients.
