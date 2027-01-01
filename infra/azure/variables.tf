variable "platform" {
  description = "Existing Azure network and resource group, plus a globally unique naming suffix."
  type = object({
    suffix         = string
    location       = string
    resource_group = string
    subnet_id      = string
  })
  validation {
    condition     = can(regex("^[a-z][a-z0-9]{4,11}$", var.platform.suffix)) && can(regex("^[a-z0-9]+$", var.platform.location)) && can(regex("^[A-Za-z0-9_-]{1,90}$", var.platform.resource_group))
    error_message = "Use a 5–12 character lowercase alphanumeric suffix starting with a letter, a region code and a simple group name."
  }
  validation {
    condition     = can(regex("(?i)^/subscriptions/[0-9a-f-]{36}/resourceGroups/[^/]+/providers/Microsoft.Network/virtualNetworks/[^/]+/subnets/[^/]+$", var.platform.subnet_id))
    error_message = "Supply a dedicated delegated subnet resource ID."
  }
}

variable "services" {
  description = "DNS names only. All secrets are provisioned outside Terraform."
  type = object({
    keycloak = string
    vault    = string
    postgres = string
    redis    = string
    kafka    = string
  })
  default = null
  validation {
    condition = var.services == null ? true : alltrue([for host in values(var.services) :
      can(regex("^([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$", host)) && length(host) <= 253
    ])
    error_message = "Supply DNS names without protocols, ports, credentials or paths."
  }
}

variable "digest" {
  type        = string
  default     = null
  description = "Canonical registry digest of the scanned release. Null prepares only the platform."
  validation {
    condition     = var.digest == null ? true : can(regex("^sha256:[0-9a-f]{64}$", var.digest)) && var.services != null
    error_message = "A release requires the five service hosts and a sha256 manifest digest."
  }
}
