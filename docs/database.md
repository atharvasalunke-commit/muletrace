# Users and dashboards

Crow's foot notation. A user's role is a column, set at registration and never updated.

```mermaid
erDiagram
    users ||--|| dashboards : owns
    dashboards ||--o{ dashboard_widgets : shows
    users ||--o{ user_banks : compares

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
    user_banks {
        bigint id PK
        varchar username FK
        varchar bank "unique per user and city"
        varchar city
    }
```

What each user owns is their dashboard's title and panels, and the list of banks they compare. Cases and money are the bank's
data and are shared by everyone.
