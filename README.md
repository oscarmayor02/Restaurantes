# pedidos-api

Backend del sistema de pedidos para restaurantes. Un solo sistema sirve a varios
restaurantes (ATA, La Burger...), cada uno con sus datos separados.

Java 21 · Spring Boot 3.5 · PostgreSQL 16 · Flyway · JWT · WebSocket (STOMP)

## Arrancar en desarrollo

```bash
docker compose up -d                       # Postgres
export PLATAFORMA_CORREO=tu@correo.com     # tu usuario de dueño de plataforma
export PLATAFORMA_CLAVE='una-clave-larga'  # mínimo 10 caracteres
mvn spring-boot:run
```

Flyway crea las tablas al arrancar. La primera vez se crea tu usuario de plataforma.

| Variable | Para qué |
|---|---|
| `DB_URL`, `DB_USUARIO`, `DB_CLAVE` | Conexión a Postgres |
| `JWT_SECRETO` | Mínimo 32 caracteres. **Obligatorio cambiarlo en producción** |
| `CORS_ORIGENES` | Dominio del frontend Angular, ej. `https://app.midominio.com` |
| `PLATAFORMA_CORREO`, `PLATAFORMA_CLAVE` | Tu usuario, solo se usan si aún no existe |

## Los tres niveles

1. **Plataforma (tú):** creas restaurantes, les cobras, los suspendes. `/api/plataforma/**`
2. **Administrador del restaurante:** entra con correo y clave. Ve solo su restaurante.
3. **Empleados:** tocan su nombre en un equipo vinculado. Solo el admin usa PIN.

El `restaurante_id` **siempre sale del token**, nunca de la URL ni del cuerpo.
Además, la base de datos usa llaves foráneas compuestas `(restaurante_id, id)`,
así que aunque el código tuviera un error, no puede mezclar datos de dos restaurantes.

## Alquilarle a un restaurante nuevo (ejemplo: La Burger)

```bash
API=http://localhost:8080

# 1. Entras a tu panel
TOKEN=$(curl -s $API/api/plataforma/login -H 'Content-Type: application/json' \
  -d '{"correo":"tu@correo.com","clave":"una-clave-larga"}' | jq -r .token)

# 2. Creas el restaurante con su administrador
curl -s $API/api/plataforma/restaurantes -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{
    "nombre":"La Burger", "codigo":"la-burger", "estado":"PRUEBA",
    "mensualidad":150000, "diaCobro":5, "mesas":8,
    "adminNombre":"Pedro", "adminCorreo":"pedro@laburger.co"}'
# -> devuelve claveTemporal y pinTemporal UNA sola vez. Entrégaselos a Pedro.

# 3. Pedro entra y carga su carta (o la cargas tú con su usuario)
ADMIN=$(curl -s $API/api/auth/admin -H 'Content-Type: application/json' \
  -d '{"correo":"pedro@laburger.co","clave":"<claveTemporal>"}' | jq -r .token)
curl -s $API/api/admin/carta/importar -H "Authorization: Bearer $ADMIN" \
  -H 'Content-Type: application/json' -d @carta-ata.json   # la de ATA viene incluida

# 4. Pedro genera un código y vincula la tableta de cocina
curl -s -X POST $API/api/admin/equipos/codigo -H "Authorization: Bearer $ADMIN"
# -> {"codigo":"482913","minutos":10}
curl -s $API/api/equipos/vincular -H 'Content-Type: application/json' \
  -d '{"codigo":"482913","nombre":"Tableta cocina"}'
# -> {"equipoToken":"..."}  El equipo lo guarda y lo manda en la cabecera X-Equipo

# 5. Cada mes generas las mensualidades y marcas las pagadas
curl -s $API/api/plataforma/cobros/generar -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"periodo":"2026-11"}'
# Si no paga: PATCH /api/plataforma/restaurantes/{id} {"estado":"SUSPENDIDO"}
# y todos sus equipos dejan de funcionar en la siguiente petición. Los datos no se borran.
```

## API

Todas las respuestas de error son `{"error": "mensaje en español"}`.

### Entrada
| Método | Ruta | Quién |
|---|---|---|
| POST | `/api/plataforma/login` | Tú |
| POST | `/api/auth/admin` | Admin con correo y clave |
| POST | `/api/auth/cambiar-clave` | Admin (obligatorio si `debeCambiarClave`) |
| POST | `/api/equipos/vincular` | Equipo nuevo, con código de 6 dígitos |
| GET | `/api/equipos/quienes` | Equipo vinculado (cabecera `X-Equipo`): lista de nombres |
| POST | `/api/equipos/entrar` | Equipo vinculado: `{empleadoId, pin?}` → token |
| GET | `/api/yo` | Cualquiera: datos de la sesión |

### Operación
| Método | Ruta | Cargos |
|---|---|---|
| GET | `/api/carta` | Todos |
| GET | `/api/salon` | Mesero, caja, admin |
| GET | `/api/salon/mesas/{n}` | Mesero, caja, admin |
| POST | `/api/salon/mesas/{n}/comandas` | Mesero, admin |
| POST | `/api/salon/mesas/{n}/mover` `{destino}` | Mesero, admin (si destino ocupado, junta) |
| GET | `/api/salon/avisos` | Mesero (los suyos), admin (todos) |
| POST | `/api/salon/comandas/{id}/entregada` | Mesero, admin ("Ya la llevé") |
| GET | `/api/cocina` | Cocina, admin |
| POST | `/api/cocina/comandas/{id}/lista` | Cocina, admin (avisa al mesero) |
| POST | `/api/cocina/comandas/{id}/deshacer` | Cocina, admin (hasta 3 min después) |
| GET | `/api/domicilios` | Caja, domiciliario, admin |
| POST | `/api/domicilios` | Caja, admin |
| POST | `/api/domicilios/{id}/comandas` | Caja, admin (agregar antes de que salga) |
| POST | `/api/domicilios/{id}/estado` `{EN_CAMINO\|ENTREGADO}` | Caja, domiciliario, admin |
| GET | `/api/caja/cuentas` | Caja, admin |
| POST | `/api/caja/pedidos/{id}/cobrar` | Caja, admin → devuelve el recibo |
| GET | `/api/caja/recibos/{numero}` | Caja, admin (reimprimir) |
| POST | `/api/items/{id}/anular` `{motivo, pin}` | Caja, mesero, admin. PIN de un admin |

### Administración (solo admin)
`GET/PATCH /api/admin/restaurante` · `PUT /api/admin/mesas` · `GET/POST/PATCH /api/admin/empleados` ·
`GET /api/admin/carta` · `POST /api/admin/carta/importar` · `POST/PATCH /api/admin/categorias` ·
`POST/PATCH /api/admin/productos` · `POST/DELETE /api/admin/notas` · `POST /api/admin/equipos/codigo` ·
`GET /api/admin/equipos` · `POST /api/admin/equipos/{id}/desvincular` · `GET /api/admin/bitacora` ·
`GET /api/reportes/resumen?periodo=dia|semana|mes&fecha=AAAA-MM-DD`

### Plataforma (solo tú)
`GET/POST /api/plataforma/restaurantes` · `PATCH /api/plataforma/restaurantes/{id}` ·
`POST /api/plataforma/restaurantes/{id}/restablecer-admin` · `GET/POST /api/plataforma/planes` ·
`GET/POST /api/plataforma/cobros` · `POST /api/plataforma/cobros/generar` · `POST /api/plataforma/cobros/{id}/pagado`

## Tiempo real

STOMP sobre WebSocket en `/ws`. En el `CONNECT` se envía `Authorization: Bearer <token>`.
Canales: `/topic/r/{restauranteId}/{canal}` con canal = `salon`, `cocina`, `caja`,
`domicilios`, `carta`, `admin` o `mesero/{empleadoId}` (avisos de "mesa lista").

Los mensajes son livianos (`{"tipo":"comanda_lista","mesa":2,...}`): el cliente vuelve a
pedir la lista que corresponda. Salen solo después de que la transacción se confirma.

## Decisiones

- **Cada envío a cocina es una comanda.** Cocina ve solo la ronda nueva, no lo que la mesa ya comió.
- **Precio congelado.** Cada producto pedido copia nombre y precio; cambiar la carta no altera ventas pasadas.
- **Nada se borra.** Productos y empleados se desactivan; restaurantes se suspenden.
- **Recibo, no factura.** El recibo dice "Documento no válido como factura electrónica".
- **Límite de intentos** en claves, PIN y códigos: 5 fallos en 5 minutos bloquean. Vive en memoria
  (sirve con un solo servidor; si se escala a varios, pasarlo a Redis).

## Pendiente para fases siguientes

Facturación electrónica DIAN · inventario · impresión automática (agente local) ·
funcionamiento sin internet · pruebas automatizadas de integración.
