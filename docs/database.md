# Users and dashboards

Crow's foot notation. A user's role is a column, set at registration and never updated.

```mermaid
erDiagram
    users ||--|| dashboards : owns
    dashboards ||--o{ dashboard_widgets : shows

    users {
        varchar username PK
        varchar password_hash
        varchar role "STAFF or SECURITY"
        datetime created_at
    }
    dashboards {
        bigint id PK
        varchar username FK "unique"
        varchar title
    }
    dashboard_widgets {
        bigint dashboard_id PK, FK
        varchar widget PK
        int position
    }
```

What each user owns is their dashboard's title and panels. Cases and money are the bank's
data and are shared by everyone.
