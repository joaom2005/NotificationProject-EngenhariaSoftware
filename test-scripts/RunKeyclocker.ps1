$env:KC_BOOTSTRAP_ADMIN_PASSWORD = Read-Host "Define a password do admin local"

docker run --name notifications-keycloak `
  -p 127.0.0.1:8082:8080 `
  -e KC_BOOTSTRAP_ADMIN_USERNAME=admin `
  -e KC_BOOTSTRAP_ADMIN_PASSWORD `
  -v notifications-keycloak-data:/opt/keycloak/data `
  quay.io/keycloak/keycloak:26.8.1 start-dev