-- =====================================================================
--  Sistema de pedidos para restaurantes · Esquema inicial
--  Postgres 14+ · Migración Flyway V1
--
--  Tres niveles de acceso:
--    1. plataforma_admin  → el dueño del software (crea y cobra restaurantes)
--    2. empleado ADMIN    → el dueño de cada restaurante (solo ve el suyo)
--    3. empleado          → mesero, cocina, caja, domiciliario
--
--  Aislamiento: toda tabla de operación lleva restaurante_id, y las llaves
--  foráneas son compuestas (restaurante_id, id), así la base de datos
--  rechaza cualquier cruce de datos entre restaurantes.
--
--  Dinero: pesos colombianos en BIGINT, sin decimales.
-- =====================================================================

-- ---------------------------------------------------------------------
-- 1. PLATAFORMA (tú)
-- ---------------------------------------------------------------------
CREATE TABLE plataforma_admin (
  id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  nombre      TEXT NOT NULL,
  correo      TEXT NOT NULL UNIQUE,
  clave_hash  TEXT NOT NULL,                 -- BCrypt
  activo      BOOLEAN NOT NULL DEFAULT TRUE,
  creado_en   TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE plan (
  id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  nombre          TEXT NOT NULL UNIQUE,      -- 'Fundador', 'Estándar'
  mensualidad     BIGINT NOT NULL CHECK (mensualidad >= 0),
  max_equipos     INT,                       -- NULL = sin límite
  activo          BOOLEAN NOT NULL DEFAULT TRUE
);

CREATE TABLE restaurante (
  id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  nombre            TEXT NOT NULL,
  codigo            TEXT NOT NULL UNIQUE     -- 'ata', 'la-burger' (para URLs y soporte)
                    CHECK (codigo ~ '^[a-z0-9-]{2,40}$'),
  estado            TEXT NOT NULL DEFAULT 'PRUEBA'
                    CHECK (estado IN ('PRUEBA','ACTIVO','SUSPENDIDO','CANCELADO')),
  plan_id           UUID REFERENCES plan(id),
  mensualidad       BIGINT NOT NULL DEFAULT 0 CHECK (mensualidad >= 0), -- precio pactado
  dia_cobro         SMALLINT NOT NULL DEFAULT 1 CHECK (dia_cobro BETWEEN 1 AND 28),
  propina_pct       NUMERIC(4,1) NOT NULL DEFAULT 10 CHECK (propina_pct BETWEEN 0 AND 30),
  color_marca       TEXT NOT NULL DEFAULT '#FFC21A',
  zona_horaria      TEXT NOT NULL DEFAULT 'America/Bogota',
  siguiente_recibo  BIGINT NOT NULL DEFAULT 1,   -- consecutivo propio de cada restaurante
  nit               TEXT,
  direccion         TEXT,
  telefono          TEXT,
  creado_en         TIMESTAMPTZ NOT NULL DEFAULT now(),
  creado_por        UUID REFERENCES plataforma_admin(id)
);

-- Lo que tú le cobras a cada restaurante cada mes
CREATE TABLE cobro_plataforma (
  id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  restaurante_id  UUID NOT NULL REFERENCES restaurante(id),
  periodo         DATE NOT NULL,             -- primer día del mes cobrado
  concepto        TEXT NOT NULL DEFAULT 'MENSUALIDAD'
                  CHECK (concepto IN ('MENSUALIDAD','IMPLEMENTACION','OTRO')),
  valor           BIGINT NOT NULL CHECK (valor >= 0),
  estado          TEXT NOT NULL DEFAULT 'PENDIENTE'
                  CHECK (estado IN ('PENDIENTE','PAGADO','ANULADO')),
  pagado_en       TIMESTAMPTZ,
  nota            TEXT,
  creado_en       TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (restaurante_id, periodo, concepto)
);

-- ---------------------------------------------------------------------
-- 2. PERSONAS Y EQUIPOS DE CADA RESTAURANTE
-- ---------------------------------------------------------------------
CREATE TABLE empleado (
  id              UUID NOT NULL DEFAULT gen_random_uuid(),
  restaurante_id  UUID NOT NULL REFERENCES restaurante(id),
  nombre          TEXT NOT NULL,
  rol             TEXT NOT NULL
                  CHECK (rol IN ('ADMIN','MESERO','COCINA','CAJA','DOMICILIARIO')),
  -- Solo los ADMIN tienen credenciales. Los demás entran tocando su nombre
  -- en un equipo ya vinculado.
  correo          TEXT,
  clave_hash      TEXT,                      -- BCrypt, para entrar desde cualquier lugar
  pin_hash        TEXT,                      -- BCrypt, para autorizar en los equipos
  debe_cambiar_clave BOOLEAN NOT NULL DEFAULT FALSE,
  activo          BOOLEAN NOT NULL DEFAULT TRUE,
  creado_en       TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (id),
  UNIQUE (restaurante_id, id),
  CONSTRAINT admin_con_credenciales CHECK (
    rol <> 'ADMIN' OR (correo IS NOT NULL AND clave_hash IS NOT NULL AND pin_hash IS NOT NULL)
  )
);
-- Un correo de administrador es único en toda la plataforma
CREATE UNIQUE INDEX empleado_correo_unico ON empleado (lower(correo)) WHERE correo IS NOT NULL;

-- Tableta de cocina, PC de caja, celular de mesero...
CREATE TABLE equipo (
  id              UUID NOT NULL DEFAULT gen_random_uuid(),
  restaurante_id  UUID NOT NULL REFERENCES restaurante(id),
  nombre          TEXT NOT NULL,             -- 'Tableta cocina'
  token_hash      TEXT NOT NULL UNIQUE,      -- SHA-256 del token guardado en el equipo
  vinculado_por   UUID NOT NULL,
  vinculado_en    TIMESTAMPTZ NOT NULL DEFAULT now(),
  ultimo_uso      TIMESTAMPTZ,
  activo          BOOLEAN NOT NULL DEFAULT TRUE,
  PRIMARY KEY (id),
  UNIQUE (restaurante_id, id),
  FOREIGN KEY (restaurante_id, vinculado_por) REFERENCES empleado (restaurante_id, id)
);

-- Código de 6 dígitos que el admin genera para vincular un equipo nuevo
CREATE TABLE codigo_vinculacion (
  codigo          CHAR(6) PRIMARY KEY CHECK (codigo ~ '^[0-9]{6}$'),
  restaurante_id  UUID NOT NULL REFERENCES restaurante(id),
  creado_por      UUID NOT NULL,
  expira_en       TIMESTAMPTZ NOT NULL,
  usado_en        TIMESTAMPTZ,
  FOREIGN KEY (restaurante_id, creado_por) REFERENCES empleado (restaurante_id, id)
);

-- ---------------------------------------------------------------------
-- 3. CARTA Y SALÓN
-- ---------------------------------------------------------------------
CREATE TABLE categoria (
  id              UUID NOT NULL DEFAULT gen_random_uuid(),
  restaurante_id  UUID NOT NULL REFERENCES restaurante(id),
  nombre          TEXT NOT NULL,
  orden           INT NOT NULL DEFAULT 0,
  activa          BOOLEAN NOT NULL DEFAULT TRUE,
  PRIMARY KEY (id),
  UNIQUE (restaurante_id, id),
  UNIQUE (restaurante_id, nombre)
);

CREATE TABLE producto (
  id              UUID NOT NULL DEFAULT gen_random_uuid(),
  restaurante_id  UUID NOT NULL REFERENCES restaurante(id),
  categoria_id    UUID NOT NULL,
  nombre          TEXT NOT NULL,
  descripcion     TEXT,
  precio          BIGINT NOT NULL CHECK (precio >= 0),
  orden           INT NOT NULL DEFAULT 0,
  activo          BOOLEAN NOT NULL DEFAULT TRUE,  -- se desactiva, nunca se borra
  PRIMARY KEY (id),
  UNIQUE (restaurante_id, id),
  FOREIGN KEY (restaurante_id, categoria_id) REFERENCES categoria (restaurante_id, id)
);

-- Notas rápidas ('Sin cebolla', 'Tres cuartos'); categoria_id NULL = para toda la carta
CREATE TABLE nota_rapida (
  id              UUID NOT NULL DEFAULT gen_random_uuid(),
  restaurante_id  UUID NOT NULL REFERENCES restaurante(id),
  categoria_id    UUID,
  texto           TEXT NOT NULL,
  orden           INT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  FOREIGN KEY (restaurante_id, categoria_id) REFERENCES categoria (restaurante_id, id)
);

CREATE TABLE mesa (
  id              UUID NOT NULL DEFAULT gen_random_uuid(),
  restaurante_id  UUID NOT NULL REFERENCES restaurante(id),
  numero          INT NOT NULL CHECK (numero > 0),
  activa          BOOLEAN NOT NULL DEFAULT TRUE,
  PRIMARY KEY (id),
  UNIQUE (restaurante_id, id),
  UNIQUE (restaurante_id, numero)
);

-- ---------------------------------------------------------------------
-- 4. OPERACIÓN
-- ---------------------------------------------------------------------
-- Un pedido es la cuenta completa de una mesa o de un domicilio.
CREATE TABLE pedido (
  id                UUID NOT NULL DEFAULT gen_random_uuid(),
  restaurante_id    UUID NOT NULL REFERENCES restaurante(id),
  tipo              TEXT NOT NULL CHECK (tipo IN ('MESA','DOMICILIO')),
  estado            TEXT NOT NULL DEFAULT 'ABIERTO'
                    CHECK (estado IN ('ABIERTO','COBRADO','CANCELADO')),
  mesa_id           UUID,
  mesero_id         UUID,
  -- Solo domicilios
  cliente_nombre    TEXT,
  cliente_telefono  TEXT,
  direccion         TEXT,
  pago_previsto     TEXT CHECK (pago_previsto IN ('EFECTIVO','TARJETA','TRANSFERENCIA')),
  estado_envio      TEXT CHECK (estado_envio IN ('EN_COCINA','EN_CAMINO','ENTREGADO')),
  domiciliario_id   UUID,
  abierto_en        TIMESTAMPTZ NOT NULL DEFAULT now(),
  cerrado_en        TIMESTAMPTZ,
  creado_por        UUID NOT NULL,
  PRIMARY KEY (id),
  UNIQUE (restaurante_id, id),
  FOREIGN KEY (restaurante_id, mesa_id)         REFERENCES mesa (restaurante_id, id),
  FOREIGN KEY (restaurante_id, mesero_id)       REFERENCES empleado (restaurante_id, id),
  FOREIGN KEY (restaurante_id, domiciliario_id) REFERENCES empleado (restaurante_id, id),
  FOREIGN KEY (restaurante_id, creado_por)      REFERENCES empleado (restaurante_id, id),
  CONSTRAINT pedido_mesa_ok CHECK (tipo <> 'MESA' OR mesa_id IS NOT NULL),
  CONSTRAINT pedido_domicilio_ok CHECK (
    tipo <> 'DOMICILIO' OR (cliente_nombre IS NOT NULL AND direccion IS NOT NULL AND mesa_id IS NULL)
  )
);
-- Una mesa solo puede tener un pedido abierto a la vez
CREATE UNIQUE INDEX una_cuenta_abierta_por_mesa
  ON pedido (restaurante_id, mesa_id) WHERE estado = 'ABIERTO' AND tipo = 'MESA';
CREATE INDEX pedido_abiertos ON pedido (restaurante_id, estado);
CREATE INDEX pedido_por_fecha ON pedido (restaurante_id, abierto_en);

-- Cada vez que el mesero toca "Enviar a cocina" se crea una comanda.
-- Así cocina solo ve la ronda nueva, no todo lo que la mesa ya comió.
CREATE TABLE comanda (
  id              UUID NOT NULL DEFAULT gen_random_uuid(),
  restaurante_id  UUID NOT NULL REFERENCES restaurante(id),
  pedido_id       UUID NOT NULL,
  estado          TEXT NOT NULL DEFAULT 'EN_COCINA'
                  CHECK (estado IN ('EN_COCINA','LISTA','ENTREGADA')),
  enviada_en      TIMESTAMPTZ NOT NULL DEFAULT now(),
  lista_en        TIMESTAMPTZ,               -- aquí se dispara el aviso al mesero
  entregada_en    TIMESTAMPTZ,
  enviada_por     UUID NOT NULL,
  PRIMARY KEY (id),
  UNIQUE (restaurante_id, id),
  FOREIGN KEY (restaurante_id, pedido_id)   REFERENCES pedido (restaurante_id, id),
  FOREIGN KEY (restaurante_id, enviada_por) REFERENCES empleado (restaurante_id, id)
);
CREATE INDEX comanda_cocina ON comanda (restaurante_id, estado, enviada_en);

CREATE TABLE pedido_item (
  id                UUID NOT NULL DEFAULT gen_random_uuid(),
  restaurante_id    UUID NOT NULL REFERENCES restaurante(id),
  comanda_id        UUID NOT NULL,
  producto_id       UUID NOT NULL,
  -- Copia del nombre y precio al momento de pedir: si mañana cambian el
  -- precio en la carta, las ventas de hoy no se alteran.
  nombre_producto   TEXT NOT NULL,
  precio_unitario   BIGINT NOT NULL CHECK (precio_unitario >= 0),
  cantidad          INT NOT NULL CHECK (cantidad > 0),
  nota              TEXT,
  anulado           BOOLEAN NOT NULL DEFAULT FALSE,
  PRIMARY KEY (id),
  UNIQUE (restaurante_id, id),
  FOREIGN KEY (restaurante_id, comanda_id)  REFERENCES comanda (restaurante_id, id),
  FOREIGN KEY (restaurante_id, producto_id) REFERENCES producto (restaurante_id, id)
);

-- Quitar un producto ya enviado: exige PIN de un ADMIN y queda registrado
CREATE TABLE anulacion (
  id              UUID NOT NULL DEFAULT gen_random_uuid(),
  restaurante_id  UUID NOT NULL REFERENCES restaurante(id),
  pedido_item_id  UUID NOT NULL UNIQUE,
  motivo          TEXT NOT NULL,
  valor           BIGINT NOT NULL CHECK (valor >= 0),
  solicitado_por  UUID NOT NULL,
  autorizado_por  UUID NOT NULL,
  creado_en       TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (id),
  FOREIGN KEY (restaurante_id, pedido_item_id) REFERENCES pedido_item (restaurante_id, id),
  FOREIGN KEY (restaurante_id, solicitado_por) REFERENCES empleado (restaurante_id, id),
  FOREIGN KEY (restaurante_id, autorizado_por) REFERENCES empleado (restaurante_id, id)
);
CREATE INDEX anulacion_por_fecha ON anulacion (restaurante_id, creado_en);

-- Cobro de un pedido. Genera un RECIBO (no es factura electrónica DIAN).
CREATE TABLE pago (
  id              UUID NOT NULL DEFAULT gen_random_uuid(),
  restaurante_id  UUID NOT NULL REFERENCES restaurante(id),
  pedido_id       UUID NOT NULL,
  numero_recibo   BIGINT NOT NULL,
  metodo          TEXT NOT NULL CHECK (metodo IN ('EFECTIVO','TARJETA','TRANSFERENCIA')),
  subtotal        BIGINT NOT NULL CHECK (subtotal >= 0),
  propina         BIGINT NOT NULL DEFAULT 0 CHECK (propina >= 0),
  total           BIGINT NOT NULL CHECK (total = subtotal + propina),
  recibido        BIGINT CHECK (recibido IS NULL OR recibido >= total),  -- efectivo entregado
  cobrado_por     UUID NOT NULL,
  cobrado_en      TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (id),
  UNIQUE (restaurante_id, numero_recibo),
  FOREIGN KEY (restaurante_id, pedido_id)   REFERENCES pedido (restaurante_id, id),
  FOREIGN KEY (restaurante_id, cobrado_por) REFERENCES empleado (restaurante_id, id)
);
CREATE INDEX pago_por_fecha ON pago (restaurante_id, cobrado_en);

-- Registro de movimientos importantes (cambios de precio, cambios de mesa,
-- empleados creados/quitados...). Para soporte y para resolver dudas.
CREATE TABLE bitacora (
  id              BIGSERIAL PRIMARY KEY,
  restaurante_id  UUID REFERENCES restaurante(id),   -- NULL = acción de plataforma
  actor_tipo      TEXT NOT NULL CHECK (actor_tipo IN ('PLATAFORMA','EMPLEADO','SISTEMA')),
  actor_id        UUID,
  accion          TEXT NOT NULL,             -- 'PRECIO_CAMBIADO', 'MESA_CAMBIADA'...
  detalle         JSONB NOT NULL DEFAULT '{}',
  creado_en       TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX bitacora_restaurante ON bitacora (restaurante_id, creado_en);

-- ---------------------------------------------------------------------
-- 5. FUNCIÓN: siguiente número de recibo (sin huecos ni duplicados)
-- ---------------------------------------------------------------------
CREATE FUNCTION tomar_numero_recibo(p_restaurante UUID) RETURNS BIGINT
LANGUAGE sql AS $$
  UPDATE restaurante
     SET siguiente_recibo = siguiente_recibo + 1
   WHERE id = p_restaurante
  RETURNING siguiente_recibo - 1;
$$;
