variable "region" {
  description = "AWS region"
  type        = string
  default     = "ap-south-1" # Mumbai
}

variable "app_image_tag" {
  description = "Tag of the image pushed to the ECR repository this stack creates"
  type        = string
  default     = "latest"
}

variable "allowed_cidrs" {
  description = "Who may reach the load balancer. Narrow this to your own IP for a private demo."
  type        = list(string)
  default     = ["0.0.0.0/0"]
}

variable "certificate_arn" {
  description = "Optional ACM certificate ARN. With one, the app is served over HTTPS and HTTP redirects to it. Without one, bearer tokens travel over plain HTTP: demo only."
  type        = string
  default     = ""
}

variable "public_origin" {
  description = "Browser origin allowed to call /mcp, e.g. https://procureiq.example.com. Defaults to the load balancer's own URL."
  type        = string
  default     = ""
}

# Ollama needs its own machine, so the cloud stack uses hosted OpenAI-compatible APIs instead.
variable "llm_base_url" {
  type    = string
  default = "https://api.openai.com/v1"
}

variable "llm_model" {
  type    = string
  default = "gpt-4o-mini"
}

variable "llm_api_key" {
  description = "API key for the chat model (stored in Secrets Manager)"
  type        = string
  sensitive   = true
}

variable "embedding_base_url" {
  type    = string
  default = "https://api.openai.com/v1"
}

variable "embedding_model" {
  description = "Must be able to return 768 numbers (the vector(768) column); text-embedding-3-small can when asked"
  type        = string
  default     = "text-embedding-3-small"
}

variable "embedding_api_key" {
  description = "API key for the embedding model; often the same as llm_api_key"
  type        = string
  sensitive   = true
}

variable "task_cpu" {
  type    = number
  default = 1024
}

variable "task_memory" {
  type    = number
  default = 2048
}

variable "db_instance_class" {
  type    = string
  default = "db.t4g.micro"
}
