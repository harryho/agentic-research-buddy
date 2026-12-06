# thread-mlr3-iris

- 2026-12-03T10:00:00Z **harry**
My mlr3 iris flow used R's svm. Can it run here?

- 2026-12-03T10:01:00Z **buddy**
Converted. The learner maps to our SVM (one-vs-one over the three species),
the features come from the dataset's own columns, and your >0.9 accuracy gate
travels onto the evaluation. The model explanation reads the scored rows:
confusion, per-class precision and recall, and the error profile.

- 2026-12-03T10:02:00Z **harry**
Run it.

- 2026-12-03T10:03:00Z **buddy**
Green. Accuracy 0.9867 against the legacy gate of 0.9.
