# VidStream on k3d

A local cluster as the real one: Traefik with the gate, cert-manager, Garage, the dataset operator and one worker, at https://vidstream.localhost.

1. Install Docker, [k3d](https://k3d.io), kubectl, [mkcert](https://github.com/FiloSottile/mkcert) (then `mkcert -install`), OpenSSL and a JDK.
2. `./up.sh` writes `.env` with new secrets. Fill in a Box app's client ID and secret; its redirect URI is `https://vidstream.localhost/login/oauth2/code/box`.
3. `./up.sh` again: it builds the images, creates the cluster and deploys. Rerun it after a code change.

Sign in at https://vidstream.localhost and create dataset `dev` for a Box folder you can read. The operator brings up its Label Studio (a first start takes a few minutes); then label at https://dev.vidstream.localhost.

`./up.sh smoke` brings up the same with a fake Box ([../smoke](../smoke)): no Box app needed, one user, one video; then `./gradlew :server:smokeTest` runs the whole flow on it (a few minutes). Give it a cluster of its own: delete one `./up.sh` made first, or its datasets scan the fake Box.

`k3d cluster delete vidstream` removes it all; `.env` stays. A cluster from before the operator (with a static `ls-dev`): delete it, then rerun `./up.sh`.
