data "azurerm_client_config" "current" {}

locals {
  group  = var.platform.resource_group
  name   = "sf-${var.platform.suffix}"
  region = var.platform.location
  vnet   = join("/", slice(split("/", var.platform.subnet_id), 0, 9))
}

resource "azurerm_container_registry" "acr" {
  name                = "sf${var.platform.suffix}acr"
  resource_group_name = local.group
  location            = local.region
  sku                 = "Basic"
  admin_enabled       = false
}

resource "azurerm_key_vault" "bootstrap" {
  name                       = "${local.name}-kv"
  resource_group_name        = local.group
  location                   = local.region
  tenant_id                  = data.azurerm_client_config.current.tenant_id
  sku_name                   = "standard"
  rbac_authorization_enabled = true
  purge_protection_enabled   = true
  soft_delete_retention_days = 7
}

resource "azurerm_user_assigned_identity" "runtime" {
  name                = "${local.name}-runtime"
  resource_group_name = local.group
  location            = local.region
}

resource "azurerm_role_assignment" "pull" {
  scope                            = azurerm_container_registry.acr.id
  role_definition_name             = "AcrPull"
  principal_id                     = azurerm_user_assigned_identity.runtime.principal_id
  principal_type                   = "ServicePrincipal"
  skip_service_principal_aad_check = true
}

resource "azurerm_role_assignment" "secrets" {
  scope                            = azurerm_key_vault.bootstrap.id
  role_definition_name             = "Key Vault Secrets User"
  principal_id                     = azurerm_user_assigned_identity.runtime.principal_id
  principal_type                   = "ServicePrincipal"
  skip_service_principal_aad_check = true
}

resource "azurerm_container_app_environment" "private" {
  name                           = "${local.name}-env"
  location                       = local.region
  resource_group_name            = local.group
  infrastructure_subnet_id       = var.platform.subnet_id
  internal_load_balancer_enabled = true
  public_network_access          = "Disabled"
  workload_profile {
    name                  = "Consumption"
    workload_profile_type = "Consumption"
  }
}

resource "azurerm_private_dns_zone" "apps" {
  name                = azurerm_container_app_environment.private.default_domain
  resource_group_name = local.group
}

resource "azurerm_private_dns_zone_virtual_network_link" "apps" {
  name                  = "${local.name}-dns"
  resource_group_name   = local.group
  private_dns_zone_name = azurerm_private_dns_zone.apps.name
  virtual_network_id    = local.vnet
  registration_enabled  = false
}

resource "azurerm_private_dns_a_record" "apps" {
  name                = "*"
  zone_name           = azurerm_private_dns_zone.apps.name
  resource_group_name = local.group
  ttl                 = 60
  records             = [azurerm_container_app_environment.private.static_ip_address]
}

output "registry" {
  value = azurerm_container_registry.acr.login_server
}
output "vault" {
  value = azurerm_key_vault.bootstrap.name
}
output "private_origin" {
  value = "https://${local.name}.${azurerm_container_app_environment.private.default_domain}"
}
