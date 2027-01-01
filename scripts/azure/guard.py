"""Fail closed before applying a saved Terraform plan. Never log its values."""
import json
import sys

APP = "azurerm_container_app.secureflow[0]"


def check(plan, mode, image):
    if mode not in ("platform", "release") or plan.get("errored") or plan.get("complete") is not True:
        raise ValueError("Incomplete plan or invalid operation")
    changes = plan["resource_changes"]
    if not changes:
        raise ValueError("Empty plan")
    apps = []
    for resource in changes:
        change = resource["change"]
        actions = change["actions"]
        if actions not in (["create"], ["update"], ["no-op"], ["read"]):
            raise ValueError("Destructive or unknown action")
        if resource["address"] == APP:
            apps.append(change)
        elif mode == "release" and actions not in (["no-op"], ["read"]):
            raise ValueError("Platform changes require separate review")
    if mode == "platform":
        if apps:
            raise ValueError("Platform must not manage an existing release")
        return
    if len(apps) != 1 or not image:
        raise ValueError("Expected one release")
    app = apps[0]["after"]
    container, = app["template"][0]["container"]
    if container["image"] != image:
        raise ValueError("Unverified image")
    ingress, = app["ingress"]
    if ingress["allow_insecure_connections"] or ingress["target_port"] != 8080:
        raise ValueError("Unexpected ingress")
    if app["identity"][0]["type"] != "UserAssigned":
        raise ValueError("Missing managed identity")


if __name__ == "__main__":
    check(json.load(sys.stdin), sys.argv[1], sys.argv[2])
    print("Plan policy passed")
