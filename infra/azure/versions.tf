terraform {
  required_version = ">= 1.12.2, < 2.0"
  required_providers {
    azurerm = {
      source  = "hashicorp/azurerm"
      version = "4.50.0"
    }
  }
  backend "azurerm" {
    use_oidc         = true
    use_azuread_auth = true
    key              = "secureflow/azure.tfstate"
  }
}

provider "azurerm" {
  features {}
  resource_provider_registrations = "none"
}
