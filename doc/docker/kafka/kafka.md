# Local Kafka for bootcamp-framework

Apache Kafka **4.3.1** in KRaft mode (no ZooKeeper) plus [kafka-ui](https://github.com/kafbat/kafka-ui),
in Docker Compose. Two shapes of the same thing:

| File | What runs | Use it for |
|---|---|---|
| `docker-compose.yml` | one node that is broker and controller at once, kafka-ui | everyday development |
| `docker-compose.cluster.yml` | three broker+controller nodes, kafka-ui | replication: ISR, `min.insync.replicas`, `acks=all`, leader failover, reassignment |
| `init-kafka.sh` | idempotent: waits for the broker, creates `bootcamp-framework-kafka` | after a first start or a wipe |

Both files publish the same host ports, so run one at a time.

No service uses Kafka yet. `bootcamp-framework-kafka` is reserved for the Spring Kafka path,
the Kafka counterpart of `bootcamp-framework-topic` on RocketMQ. The services' client comes from
Spring Boot's dependency management: spring-kafka 4.2.0, kafka-clients 4.4.0. A 4.4 client talks to an older
4.3 broker with no extra setting (it negotiates API versions down).

## First start

```shell
cd doc/docker/kafka
docker compose up -d --wait
./init-kafka.sh
```

- Bootstrap for processes on the Mac: `127.0.0.1:9092`
- kafka-ui: http://127.0.0.1:8895 (no login)
- Inside the compose network (kafka-ui, the CLI tools): `kafka:19092`

## Day to day

```shell
docker compose up -d --wait     # start; topics and data live in the kafka-data volume
docker compose stop             # stop, keep data
docker compose down -v          # wipe, then repeat "First start"
docker compose logs -f kafka
./init-kafka.sh                 # safe any time
```

The CLI tools ship in the image. They are JVMs, so give them a small heap of their own; the
container's `KAFKA_HEAP_OPTS` is the broker's:

```shell
k() { docker compose exec -T -e KAFKA_HEAP_OPTS=-Xmx128m kafka "/opt/kafka/bin/$1" "${@:2}"; }

k kafka-topics.sh --bootstrap-server kafka:19092 --describe --topic bootcamp-framework-kafka
k kafka-console-producer.sh --bootstrap-server kafka:19092 --topic bootcamp-framework-kafka
k kafka-console-consumer.sh --bootstrap-server kafka:19092 --topic bootcamp-framework-kafka --from-beginning \
  --formatter-property print.partition=true --formatter-property print.offset=true
k kafka-consumer-groups.sh --bootstrap-server kafka:19092 --describe --all-groups
k kafka-dump-log.sh --files /var/lib/kafka/data/bootcamp-framework-kafka-0/00000000000000000000.log
k kafka-metadata-quorum.sh --bootstrap-server kafka:19092 describe --status
```

Kafka 4.2+ renamed several CLI options (KIP-1147): `--command-property` instead of
`--producer-property`/`--consumer-property`, `--reader-property` and `--formatter-property`
instead of `--property`. The old names still work; `--help` marks them deprecated.

## Three-node cluster

```shell
docker compose down                                   # the single node and the cluster share ports
docker compose -f docker-compose.cluster.yml up -d --wait
./init-kafka.sh                                       # detects the cluster, creates topics with 3 replicas
docker compose -f docker-compose.cluster.yml exec -T -e KAFKA_HEAP_OPTS=-Xmx128m kafka-1 \
  /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka-1:19092 --describe --topic bootcamp-framework-kafka
docker compose -f docker-compose.cluster.yml stop kafka-2   # watch Isr shrink; acks=all still works with 2 of 3
docker compose -f docker-compose.cluster.yml start kafka-2  # Isr is back to 1,2,3 within seconds
```

After a restart the replicas rejoin the ISR within seconds, but leadership stays where it moved:
the partitions kafka-2 led keep their new leader until a preferred-leader election (automatic,
checked every 5 minutes, or `kafka-leader-election.sh --election-type preferred --all-topic-partitions`).

Clients still bootstrap on `127.0.0.1:9092` and are then sent to the partition leader at
`127.0.0.1:9092`, `9093` or `9094` (kafka-1, 2, 3). The cluster defaults are production-shaped:
replication factor 3 and `min.insync.replicas=2`. The volumes `kafka-1-data` to `kafka-3-data`
are separate from the single node's `kafka-data`.

## Listeners: why there are two client addresses

A Kafka client asks any broker for metadata and then connects to the address the broker
*advertises* for the listener it came in on. A container sees its own `127.0.0.1`, the Mac sees
the published port, so one address cannot serve both. Each broker therefore has two client
listeners:

| Listener | Port in the container | Advertised as | Used by |
|---|---|---|---|
| `HOST` | 9092 | `127.0.0.1:9092` (cluster: 9092 / 9093 / 9094) | Java processes on the Mac |
| `INTERNAL` | 19092 | `kafka:19092` (cluster: `kafka-N:19092`) | kafka-ui, CLI tools, brokers among themselves |
| `CONTROLLER` | 9093 | not advertised | the KRaft quorum |

The RocketMQ stack solves the same problem by sharing the broker's network namespace with its
dashboard. Kafka can advertise per listener, so it doesn't have to. A containerised service
would bootstrap on `kafka:19092`.

## Settings that differ from production defaults

| Setting | Here | Why |
|---|---|---|
| internal topics' replication factor and min ISR | 1 (single node), 3 / 2 (cluster) | a single node cannot hold three replicas |
| `group.initial.rebalance.delay.ms` | 0 | no 3 s wait before a new group's first assignment |
| `log.retention.check.interval.ms` | 30 s (default 5 min) | retention deletes become observable in a couple of minutes |
| `num.partitions` | 3 | auto-created topics get more than one partition |

## Memory

Single node: broker 512 MB heap, kafka-ui 256 MB heap, about 650 MB resident together. Cluster:
three brokers at 384 MB each. The Docker Desktop VM also holds Nacos, its MySQL and RocketMQ.
Stop RocketMQ while running the cluster if the VM is short of memory.

## Data

`/var/lib/kafka/data` in the `kafka-data` volume. The image runs as uid 1000 and the directory
already exists in the image, so a fresh named volume is created with the right owner and no
init container is needed, unlike the RocketMQ stack.

## How the services use it

The producer publishes `MessageEvent` JSON (`POST /message/kafka-send`, next to
`POST /message/rocketmq-send`); the microservice's `KafkaMessageConsumer` handles one record per
call through the same `MessageEventHandler` as the RocketMQ consumer. Connection and client
settings come from Nacos (`spring.kafka.*` in `doc/docker/nacos/seed/`). Boot builds the Kafka
producer and consumer once at startup, so changing them in Nacos needs a restart.

### When a record cannot be handled

| | Kafka, `bootcamp.kafka.listener=standard` (default) | Kafka, `=retry-topic` | RocketMQ (`BootcampFrameworkConsumer`) |
|---|---|---|---|
| Retry | in place, 3 x 5 s (`bootcamp.kafka.retry.*`) | via `<topic>-retry-*` topics, 10 s / 30 s / 60 s | via `%RETRY%<group>`, broker delays 10 s / 30 s / 1 min |
| While retrying | the listener thread waits, so every partition it reads stalls (all of them with the default `concurrency` of 1) | the topic keeps moving | the queue keeps moving |
| Same-key order | kept | later records overtake | later records overtake |
| Unparseable value | dead letter at once | dead letter at once | retried like any other failure |
| Gives up into | `<topic>-dlt` (same partition number) | `<topic>-dlt` (same topic) | `%DLQ%<consumer group>` |
| With no configuration | 10 attempts within a fraction of a second, one ERROR line, then skipped: no dead letter | — | -1 = 16 retries over hours; orderly mode: retried every second, forever, and the queue stops |
| A 20 s downstream outage | a few records fail; everything else waits about 20 s; order kept | every record that arrives meanwhile goes through a retry topic; nothing waits; order lost | same as `retry-topic` |
| Dead letter carries | the exception class, message and stack trace in `kafka_dlt-*` headers (5–6 KB) | the same information under different names, `kafka_exception-*` / `kafka_original-*`, plus one `retry_topic-*` set per hop | original topic and message id, retry count; no exception (find it in the consumer log by message id) |

Rules that keep a failure from turning into data loss:

- **Rethrow.** A listener that logs an exception and returns tells both brokers the message was
  handled; it is committed past (Kafka) or acknowledged (RocketMQ) and never retried.
- **Create the dead-letter topic up front** (`init-kafka.sh` does). If it is missing and the broker
  does not auto-create topics, every dead letter waits `max.block.ms` (60 s) for metadata and
  fails, and the partition never moves on.
- **Size the retries to the outages you expect.** An outage longer than the blocking retries
  (15 s here) can send records to the dead-letter topic; they then have to be replayed.
- **Blocking or not is a choice between order and availability.** Blocking retries keep the order
  of a key but stop the whole listener thread; retry topics and RocketMQ's retry queue keep going but
  let later messages of the same key overtake the failed one. Raise `concurrency` towards the
  partition count if one bad record must not stall the other partitions.
- **spring-kafka 4.x names the dead-letter topic `<topic>-dlt`** (2.x used `<topic>.DLT`). If the old
  name was created up front and the broker auto-creates topics, dead letters silently go to a new
  `-dlt` topic and the old one stays empty.
- **Dead letters use their own producer** with a short `linger.ms`, so a long `linger.ms` on the
  application producer is not paid once per dead letter while the consumer is not polling.

### Replaying dead letters

Fix the cause first; replaying into the same failure sends the records straight back. Read the
dead-letter topic with a separate consumer group, resend each value to the source topic, and commit
after each resend (or every few). Keep `max.poll.records` small enough that one poll's resends finish
well inside `max.poll.interval.ms`; committing only after a large poll can exceed it, lose the
commit, and resend the whole poll again. The `kafka_dlt-*` headers carry the original topic,
partition, offset, exception and stack trace; dead letters from `retry-topic` mode carry the same
under `kafka_original-*` / `kafka_exception-*`, so a replay tool has to read both.

RocketMQ: the dead-letter queue is per consumer group, one queue, created read-write (perm 6) on
5.3.1, so it can be consumed directly; messages can also be resent from the dashboard
(`http://127.0.0.1:8890`).
