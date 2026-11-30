# VidStream on k3d

A local cluster as the real one: Traefik with the gate, cert-manager, Garage and one worker, at https://vidstream.localhost.

1. Install Docker, [k3d](https://k3d.io), kubectl, [mkcert](https://github.com/FiloSottile/mkcert) (then `mkcert -install`), OpenSSL and a JDK.
2. `./up.sh` writes `.env` with new secrets. Fill in a Box app's client ID and secret; its redirect URI is `https://vidstream.localhost/login/oauth2/code/box`.
3. `./up.sh` again: it builds the images, creates the cluster and deploys. Rerun it after a code change.

Sign in at https://vidstream.localhost and create a dataset for a Box folder you can read.

`k3d cluster delete vidstream` removes it all; `.env` stays.
