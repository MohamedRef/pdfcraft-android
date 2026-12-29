#!/usr/bin/env bash
# Train the Arabic model. Run in the work folder of README.md: train.sh start, then
# train.sh round <name> <from checkpoint> <list of .lstmf files> <learning rate>.
set -euo pipefail

best=best/ara.traineddata # github.com/tesseract-ocr/tessdata_best
start=start/ara/ara.traineddata

case "${1:-}" in
start)
  mkdir -p old new start round1
  combine_tessdata -u "$best" old/ara.
  unicharset_extractor --output_unicharset new/lines.unicharset --norm_mode 3 gt/*.txt ld/ara/ara.training_text
  merge_unicharsets old/ara.lstm-unicharset new/lines.unicharset new/ara.unicharset
  for list in word number punc; do
    dawg2wordlist old/ara.lstm-unicharset "old/ara.lstm-$list-dawg" "new/$list"
  done
  combine_lang_model --input_unicharset new/ara.unicharset --script_dir ld --output_dir start --lang ara \
    --lang_is_rtl --words new/word --numbers new/number --puncs new/punc --version_str "ara+digits"
  # keep the published layers up to the last, which is made anew at tessdata_fast's size
  ls "$PWD"/gt/[01]_*.lstmf > round1.list
  lstmtraining --continue_from old/ara.lstm --old_traineddata "$best" --append_index 5 \
    --net_spec '[Lfx192 O1c1]' --traineddata "$start" --model_output round1/ara \
    --train_listfile round1.list --learning_rate 0.001 --max_iterations 400000
  ;;
round)
  mkdir -p "$2"
  lstmtraining --reset_learning_rate --learning_rate "$5" --continue_from "$3" --traineddata "$start" \
    --model_output "$2/ara" --train_listfile "$4" --max_iterations 400000 --max_image_MB 3000
  ;;
*)
  sed -n '2,3p' "$0"
  exit 2
  ;;
esac
