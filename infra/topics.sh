#!/usr/bin/env bash
set -euo pipefail
for type in ProcessPayment ReserveInventory GenerateInvoice CreateShipment SendNotification BenchmarkTask ValidateDataset Preprocess GenerateEmbeddings BuildIndex Evaluate Publish ValidateUpload Transcode1080p Transcode720p GenerateThumbnail ContentModeration StoreAssets NotifyUser; do
 /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:9092 --create --if-not-exists --topic "dagrion.tasks.$type" --partitions 6 --replication-factor 1
done
/opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:9092 --create --if-not-exists --topic dagrion.results --partitions 6 --replication-factor 1
