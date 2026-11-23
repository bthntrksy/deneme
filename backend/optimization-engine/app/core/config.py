from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    app_name: str = "Tripoqus Optimization Engine"
    environment: str = "development"

    # LLM ve 19 istekte bir anahtar degistirme ayarlari
    llm_provider: str = "gemini"
    llm_api_keys: str = ""
    llm_max_requests_per_key: int = 19

    # Rota saglayici ayarlari
    routing_provider: str = "OPENROUTESERVICE"
    ors_api_key: str = ""
    osrm_base_url: str = "http://router.project-osrm.org"

    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore",
    )

    @property
    def parsed_llm_keys(self) -> list[str]:
        return [k.strip() for k in self.llm_api_keys.split(",") if k.strip()]


settings = Settings()