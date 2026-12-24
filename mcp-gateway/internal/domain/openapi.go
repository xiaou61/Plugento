package domain

// OpenAPIParameter 描述一个 OpenAPI 操作的 path/query/header 入参。
type OpenAPIParameter struct {
	Name     string `json:"name"`
	In       string `json:"in"`
	Required bool   `json:"required"`
}

// OpenAPIOperation 是从 OpenAPI 文档解析得到的 operation → 工具映射（含白名单与其他操作元数据）。
type OpenAPIOperation struct {
	Name        string             `json:"name"`
	Method      string             `json:"method"`
	Path        string             `json:"path"`
	Description string             `json:"description"`
	ReadOnly    bool               `json:"readOnly"`
	Destructive bool               `json:"destructive"`
	HighRisk    bool               `json:"highRisk"`
	Enabled     bool               `json:"enabled"`
	HasBody     bool               `json:"hasBody"`
	BodyParam   string             `json:"bodyParam,omitempty"`
	Parameters  []OpenAPIParameter `json:"parameters"`
	Tool        Tool               `json:"tool"`
}
