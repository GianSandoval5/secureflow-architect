locals {
  runtime_env = var.services == null ? {} : {
    SPRING_PROFILES_ACTIVE = "azure"
    KEYCLOAK_PUBLIC        = "https://${var.services.keycloak}"
    DB_URL                 = "jdbc:postgresql://${var.services.postgres}:5432/secureflow?sslmode=verify-full&sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory"
    VAULT_ADDR             = "https://${var.services.vault}"
    VAULT_LOGIN            = "/identity/approle"
    KAFKA_BOOTSTRAP        = "${var.services.kafka}:9093"
    REDIS_HOST             = var.services.redis
    REDIS_PORT             = "6380"
  }
  references = toset(["approle", "kafka-jaas", "cache-password"])
}

resource "azurerm_container_app" "secureflow" {
  count                        = var.digest == null ? 0 : 1
  name                         = local.name
  resource_group_name          = local.group
  container_app_environment_id = azurerm_container_app_environment.private.id
  revision_mode                = "Single"
  workload_profile_name        = "Consumption"
  depends_on                   = [azurerm_role_assignment.secrets, azurerm_role_assignment.pull]

  lifecycle {
    prevent_destroy = true
  }

  identity {
    type         = "UserAssigned"
    identity_ids = [azurerm_user_assigned_identity.runtime.id]
  }
  registry {
    server   = azurerm_container_registry.acr.login_server
    identity = azurerm_user_assigned_identity.runtime.id
  }
  dynamic "secret" {
    for_each = local.references
    content {
      name                = secret.value
      identity            = azurerm_user_assigned_identity.runtime.id
      key_vault_secret_id = "${azurerm_key_vault.bootstrap.vault_uri}secrets/${secret.value}"
    }
  }

  # Reachable from the VNet. The environment itself has an internal load balancer only.
  ingress {
    external_enabled           = true
    allow_insecure_connections = false
    target_port                = 8080
    transport                  = "auto"
    traffic_weight {
      latest_revision = true
      percentage      = 100
    }
  }
  template {
    min_replicas = 1
    max_replicas = 1
    volume {
      name         = "credentials"
      storage_type = "Secret"
    }
    container {
      name   = "secureflow"
      image  = "${azurerm_container_registry.acr.login_server}/secureflow@${var.digest}"
      cpu    = 1
      memory = "2Gi"
      volume_mounts {
        name = "credentials"
        path = "/identity"
      }
      dynamic "env" {
        for_each = local.runtime_env
        content {
          name  = env.key
          value = env.value
        }
      }
      env {
        name        = "KAFKA_JAAS"
        secret_name = "kafka-jaas"
      }
      env {
        name        = "CACHE_PASSWORD"
        secret_name = "cache-password"
      }
      startup_probe {
        transport               = "TCP"
        port                    = 8080
        interval_seconds        = 5
        failure_count_threshold = 30
      }
      readiness_probe {
        transport        = "HTTP"
        port             = 8080
        path             = "/actuator/health"
        timeout          = 5
        interval_seconds = 10
      }
      liveness_probe {
        transport        = "TCP"
        port             = 8080
        interval_seconds = 20
      }
    }
  }
}
