"""Facade module preserving backwards compatibility with existing imports."""

from services.tools import ANALYSIS_TOOLS, TOOL_REGISTRY, execute_analysis_tool
from services.tools.anomalies import (
    detect_categorical_and_pattern_anomalies,
    detect_multivariate_anomalies,
    detect_numeric_outliers,
)
from services.tools.cleaning import (
    preview_cleaning_transformation,
    suggest_cleaning_actions,
)
from services.tools.profiling import (
    dataset_overview,
    get_value_distribution,
    profile_columns,
)
from services.tools.quality import (
    assess_data_quality,
    detect_duplicates,
    validate_schema,
)
from services.tools.statistics import (
    analyze_correlations,
    compute_statistics,
    grouped_statistics,
)
from services.tools.support import (
    compare_columns,
    detect_suspicious_relationships,
    query_rows,
)

__all__ = [
    "ANALYSIS_TOOLS",
    "TOOL_REGISTRY",
    "execute_analysis_tool",
    "dataset_overview",
    "profile_columns",
    "get_value_distribution",
    "assess_data_quality",
    "detect_duplicates",
    "validate_schema",
    "compute_statistics",
    "analyze_correlations",
    "grouped_statistics",
    "detect_numeric_outliers",
    "detect_multivariate_anomalies",
    "detect_categorical_and_pattern_anomalies",
    "suggest_cleaning_actions",
    "preview_cleaning_transformation",
    "compare_columns",
    "detect_suspicious_relationships",
    "query_rows",
]
