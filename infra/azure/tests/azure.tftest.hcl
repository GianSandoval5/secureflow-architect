mock_provider "azurerm" {
  mock_data "azurerm_client_config" {
    defaults = { tenant_id = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa" }
  }
  mock_resource "azurerm_user_assigned_identity" {
    override_during = plan
    defaults = {
      id           = "/subscriptions/11111111-1111-1111-1111-111111111111/resourceGroups/rg-test/providers/Microsoft.ManagedIdentity/userAssignedIdentities/sf-staging-runtime"
      principal_id = "22222222-2222-2222-2222-222222222222"
    }
  }
  mock_resource "azurerm_container_registry" {
    override_during = plan
    defaults = {
      id           = "/subscriptions/11111111-1111-1111-1111-111111111111/resourceGroups/rg-test/providers/Microsoft.ContainerRegistry/registries/sfstagingacr"
      login_server = "sfstagingacr.azurecr.io"
    }
  }
  mock_resource "azurerm_key_vault" {
    override_during = plan
    defaults = {
      id        = "/subscriptions/11111111-1111-1111-1111-111111111111/resourceGroups/rg-test/providers/Microsoft.KeyVault/vaults/sf-staging-kv"
      vault_uri = "https://sf-staging-kv.vault.azure.net/"
    }
  }
  mock_resource "azurerm_container_app_environment" {
    defaults = {
      default_domain    = "example.eastus.azurecontainerapps.io"
      static_ip_address = "10.0.0.10"
    }
  }
}
variables {
  platform = {
    suffix         = "staging"
    resource_group = "rg-test"
    location       = "eastus"
    subnet_id      = "/subscriptions/11111111-1111-1111-1111-111111111111/resourceGroups/rg-test/providers/Microsoft.Network/virtualNetworks/lab/subnets/apps"
  }
}

run "platform_only" {
  command = plan
  assert {
    condition     = length(azurerm_container_app.secureflow) == 0 && azurerm_container_app_environment.private.internal_load_balancer_enabled && azurerm_container_app_environment.private.public_network_access == "Disabled" && endswith(azurerm_private_dns_zone_virtual_network_link.apps.virtual_network_id, "/virtualNetworks/lab")
    error_message = "Provision only the private platform before a release."
  }
  assert {
    condition     = !azurerm_container_registry.acr.admin_enabled && azurerm_key_vault.bootstrap.rbac_authorization_enabled && azurerm_key_vault.bootstrap.purge_protection_enabled && azurerm_role_assignment.pull.role_definition_name == "AcrPull" && azurerm_role_assignment.secrets.role_definition_name == "Key Vault Secrets User"
    error_message = "Unexpected elevated runtime permissions."
  }
}

run "release" {
  command = plan
  variables {
    services = {
      keycloak = "login.example.org"
      vault    = "vault.example.org"
      kafka    = "broker.example.org"
      redis    = "cache.example.org"
      postgres = "db.example.org"
    }
    digest = "sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
  }
  assert {
    condition     = azurerm_container_app.secureflow[0].identity[0].type == "UserAssigned" && !azurerm_container_app.secureflow[0].ingress[0].allow_insecure_connections && azurerm_container_app.secureflow[0].ingress[0].target_port == 8080 && azurerm_container_app.secureflow[0].template[0].container[0].readiness_probe[0].path == "/actuator/health"
    error_message = "Check identity, TLS and readiness."
  }
  assert {
    condition     = azurerm_container_app.secureflow[0].template[0].container[0].image == "sfstagingacr.azurecr.io/secureflow@${var.digest}"
    error_message = "Expected an immutable registry reference."
  }
  assert {
    condition     = length(azurerm_container_app.secureflow[0].secret) == 3 && azurerm_container_app.secureflow[0].template[0].container[0].volume_mounts[0].path == "/identity" && one([for item in azurerm_container_app.secureflow[0].template[0].container[0].env : item.value if item.name == "KEYCLOAK_PUBLIC"]) == "https://login.example.org"
    error_message = "The release must use the secret volume and the HTTPS origin."
  }
}

run "reject_tag" {
  command = plan
  variables {
    digest   = "latest"
    services = { keycloak = "a.example", vault = "b.example", kafka = "c.example", redis = "d.example", postgres = "e.example" }
  }
  expect_failures = [var.digest]
}
run "reject_missing_hosts" {
  command = plan
  variables {
    digest = "sha256:0000000000000000000000000000000000000000000000000000000000000000"
  }
  expect_failures = [var.digest]
}
run "reject_embedded_credentials" {
  command = plan
  variables {
    services = { keycloak = "a.example", vault = "user@b.example", kafka = "c.example", redis = "d.example", postgres = "e.example" }
  }
  expect_failures = [var.services]
}
